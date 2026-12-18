package com.socialapp.feed.service;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.dto.PostDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads pull a bounded, recency-ordered candidate window out of Redis, then
 * re-rank it by a Hacker-News-style gravity score: engagement (reactions +
 * heavier-weighted comments) pushes a post up, but the boost decays as the
 * post ages, so a post that went viral yesterday doesn't permanently bury
 * everything posted since. Fanout (see FeedFanoutService) still writes pure
 * recency into the ZSET — ranking only happens at read time, which keeps
 * writes cheap and means the ranking formula can change without touching any
 * stored data.
 * <p>
 * PostClient carries its own Resilience4j circuit breaker + fallback (see
 * application.yml and PostClientFallbackFactory) — if post-service is down,
 * fetchPosts() below simply gets an empty list back instead of throwing, so a
 * feed request degrades to "temporarily empty" rather than failing outright.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedQueryService {

    private static final String FEED_KEY_PREFIX = "feed:";
    private static final String SEEN_KEY_PREFIX = "feed:seen:";
    /** Seen-post markers don't need to live forever — this is long enough to cover the 7-day flop window below with room to spare. */
    private static final Duration SEEN_TTL = Duration.ofDays(14);

    /** How far back into each user's feed a read is willing to re-rank. */
    private static final int CANDIDATE_POOL_SIZE = 200;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_MARK_SEEN_IDS = 100;

    private static final double REACTION_WEIGHT = 1.0;
    private static final double COMMENT_WEIGHT = 2.0;
    /** Hacker News uses 1.8; a social feed wants engagement to decay a bit slower. */
    private static final double GRAVITY = 1.5;

    /** A post you've already seen is de-prioritized, not hidden — it can still resurface if there's little else to show. */
    private static final double SEEN_PENALTY = 0.3;
    /** Never-seen posts older than this are dropped from the feed entirely ("flopped") rather than just decayed further. */
    private static final Duration FLOP_AGE = Duration.ofDays(7);

    private final StringRedisTemplate redisTemplate;
    private final PostClient postClient;

    public List<PostDto> getFeed(String userId, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Invalid pagination parameters: page must be >= 0 and size must be between 1 and 100");
        }
        String key = FEED_KEY_PREFIX + userId;

        Set<String> pool = redisTemplate.opsForZSet().reverseRange(key, 0, CANDIDATE_POOL_SIZE - 1);
        if (pool == null || pool.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> postIds = new ArrayList<>(new LinkedHashSet<>(pool));
        Set<String> seenIds = redisTemplate.opsForSet().members(SEEN_KEY_PREFIX + userId);
        if (seenIds == null) {
            seenIds = Collections.emptySet();
        }
        final Set<String> seen = seenIds;

        List<PostDto> fetched = fetchPosts(postIds, userId);
        Instant now = Instant.now();
        Comparator<PostDto> byRank = Comparator.comparingDouble((PostDto post) -> rankScore(post, seen, now)).reversed();
        // #208: only apply the 7-day unseen flop filter when at least one post in the pool is fresh;
        // otherwise keep all fetched posts ranked so stale feeds and pagination never collapse after markSeen.
        boolean hasFresh = fetched.stream()
                .anyMatch(post -> post.createdAt() == null
                        || Duration.between(post.createdAt(), now).compareTo(FLOP_AGE) < 0);
        List<PostDto> ranked = fetched.stream()
                .filter(post -> !hasFresh || !isFlopped(post, seen, now))
                .sorted(byRank)
                .toList();

        int from = Math.min(page * size, ranked.size());
        int to = Math.min(from + size, ranked.size());
        return ranked.subList(from, to);
    }

    /** Records that [userId] has had these posts rendered in their feed — drops null/blank IDs and caps at 100 (#230). */
    public void markSeen(String userId, List<String> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return;
        }
        List<String> validIds = postIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .distinct()
                .limit(MAX_MARK_SEEN_IDS)
                .toList();
        if (validIds.isEmpty()) {
            return;
        }
        String key = SEEN_KEY_PREFIX + userId;
        redisTemplate.opsForSet().add(key, validIds.toArray(new String[0]));
        redisTemplate.expire(key, SEEN_TTL);
    }

    private boolean isFlopped(PostDto post, Set<String> seen, Instant now) {
        if (post.createdAt() == null || seen.contains(post.id())) {
            return false;
        }
        return Duration.between(post.createdAt(), now).compareTo(FLOP_AGE) >= 0;
    }

    private double rankScore(PostDto post, Set<String> seen, Instant now) {
        double ageHours = post.createdAt() == null
                ? 0
                : Duration.between(post.createdAt(), now).toMinutes() / 60.0;

        // Pure time decay — with zero engagement this alone reduces to a plain
        // recency ordering, so a feed of never-reacted-to posts still reads
        // newest-first exactly like before this feature existed.
        double recencyScore = 1.0 / Math.pow(ageHours + 2, GRAVITY);

        // Multiplicative boost from engagement, comments weighted heavier than
        // reactions since leaving a comment is a stronger signal than a tap.
        double engagement = REACTION_WEIGHT * post.reactionCount() + COMMENT_WEIGHT * post.commentCount();
        double engagementBoost = Math.log(1 + engagement);

        double score = recencyScore * (1 + engagementBoost);
        return seen.contains(post.id()) ? score * SEEN_PENALTY : score;
    }

    private List<PostDto> fetchPosts(List<String> postIds, String viewerId) {
        var response = postClient.getBatch(String.join(",", postIds), viewerId);
        if (response == null || response.data() == null) {
            return Collections.emptyList();
        }
        return response.data();
    }
}
