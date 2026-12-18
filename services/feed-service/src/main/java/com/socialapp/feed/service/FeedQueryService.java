package com.socialapp.feed.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.dto.FeedRecommendations.Item;
import com.socialapp.feed.dto.FeedRecommendations.Reason;
import com.socialapp.feed.dto.PostDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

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
@Service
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
    private final FeedRecommendationCache recommendations;
    private final FeedPageOrder pageOrder;
    private final UserClient userClient;
    private final double tasteRatio;
    private final double friendBoost;

    public FeedQueryService(StringRedisTemplate redisTemplate, PostClient postClient,
                            FeedRecommendationCache recommendations, FeedPageOrder pageOrder,
                            @Value("${feed.recommendation.ratio:0.30}") double tasteRatio,
                            @Value("${feed.recommendation.friend-boost:1.5}") double friendBoost,
                            UserClient userClient) {
        this.redisTemplate = redisTemplate;
        this.postClient = postClient;
        this.recommendations = recommendations;
        this.pageOrder = pageOrder;
        this.userClient = userClient;
        this.tasteRatio = Math.max(0, Math.min(1, tasteRatio));
        this.friendBoost = friendBoost;
    }

    public List<PostDto> getFeed(String userId, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Invalid pagination parameters: page must be >= 0 and size must be between 1 and 100");
        }
        if (page > 0) {
            try {
                FeedPageOrder.Order saved = pageOrder.get(userId, size);
                if (saved != null) {
                    boolean hasFriendItems = hasFriendItems(saved.recommendations());
                    Set<String> friends = hasFriendItems ? currentFriends(userId) : Set.of();
                    Set<String> followed = hasFriendItems ? followedIds(userId) : Set.of();
                    return pageOrder.page(saved, page, size,
                            ids -> hydratePage(ids, userId, saved.recommendations(), friends, followed));
                }
            } catch (DataAccessException | JsonProcessingException | IllegalArgumentException ignored) {
                // Order storage is optional to the ordinary feed.
            }
            return slice(rankedOrdinaryFeed(userId, followedIds(userId)), page, size);
        }
        Set<String> followed = followedIds(userId);
        Map<String, Item> items = recommendations.get(userId).stream()
                .filter(item -> item.reason() == Reason.FRIEND_RATED || tasteRatio > 0 && !followed.contains(item.postId()))
                .collect(Collectors.toMap(Item::postId, Function.identity()));
        if (!items.isEmpty()) {
            try {
                return startPersonalizedFeed(userId, size, followed, items);
            } catch (DataAccessException | JsonProcessingException | IllegalArgumentException ignored) {
                // Recommendation cache and ordering are optional to the ordinary feed.
            }
        }
        // Later pages continue the order page zero actually served, even on a cold cache.
        List<PostDto> ranked = rankedOrdinaryFeed(userId, followed);
        try {
            pageOrder.begin(userId, size, ranked, Map.of());
        } catch (DataAccessException | JsonProcessingException ignored) {
            pageOrder.clear(userId, size);
        }
        return slice(ranked, 0, size);
    }

    private Set<String> followedIds(String userId) {
        Set<String> pool = redisTemplate.opsForZSet().reverseRange(FEED_KEY_PREFIX + userId, 0, CANDIDATE_POOL_SIZE - 1);
        return pool == null ? Set.of() : pool;
    }

    private List<PostDto> rankedOrdinaryFeed(String userId, Set<String> followed) {
        if (followed.isEmpty()) {
            return List.of();
        }
        return rankFollowed(fetchPosts(new ArrayList<>(followed), userId), seenIds(userId), Instant.now());
    }

    private List<PostDto> slice(List<PostDto> ranked, int page, int size) {
        int from = (int) Math.min((long) page * size, ranked.size());
        int to = (int) Math.min((long) from + size, ranked.size());
        return ranked.subList(from, to);
    }

    private List<PostDto> startPersonalizedFeed(String userId, int size, Set<String> followed,
                                                Map<String, Item> items) throws JsonProcessingException {
        Set<String> ids = new LinkedHashSet<>(followed);
        ids.addAll(items.keySet());
        Map<String, PostDto> visible = fetchVisible(new ArrayList<>(ids), userId);
        Set<String> friends = hasFriendItems(items) ? currentFriends(userId) : Set.of();
        var feedPosts = new ArrayList<PostDto>();
        var tastePosts = new ArrayList<PostDto>();
        Map<String, Item> recommended = new LinkedHashMap<>();
        for (PostDto post : visible.values()) {
            Item item = items.get(post.id());
            if (canRecommend(post, item, userId, friends)) {
                PostDto annotated = post.withRecommendation(item);
                (item.reason() == Reason.FRIEND_RATED ? feedPosts : tastePosts).add(annotated);
                recommended.put(post.id(), item);
            } else if (followed.contains(post.id())) {
                feedPosts.add(post);
            }
        }
        Set<String> seen = seenIds(userId);
        Instant now = Instant.now();
        tastePosts.sort(rankOrder(seen, now));
        List<PostDto> mixed = FeedRecommendationMixer.mix(rankFollowed(feedPosts, seen, now), tastePosts, tasteRatio);
        pageOrder.begin(userId, size, mixed, recommended);
        return slice(mixed, 0, size);
    }

    private Map<String, PostDto> hydratePage(List<String> ids, String userId, Map<String, Item> recommendations,
                                          Set<String> friends, Set<String> followed) {
        // BR-09: hydrate through post-service again to enforce current privacy and blocks.
        Map<String, PostDto> visible = fetchVisible(ids, userId);
        for (String id : ids) {
            Item item = recommendations.get(id);
            if (item != null) {
                visible.computeIfPresent(id, (ignored, post) -> {
                    if (canRecommend(post, item, userId, friends)) {
                        return post.withRecommendation(item);
                    }
                    return item.reason() == Reason.FRIEND_RATED && followed.contains(id) ? post : null;
                });
            }
        }
        return visible;
    }

    private boolean hasFriendItems(Map<String, Item> items) {
        return items.values().stream().anyMatch(item -> item.reason() == Reason.FRIEND_RATED);
    }

    private Set<String> currentFriends(String viewerId) {
        try {
            var friends = userClient.getFriendIds(viewerId);
            return friends == null ? Set.of() : Set.copyOf(friends);
        } catch (RuntimeException ignored) {
            // BR-09: without a current friend list, omit friend recommendations.
            return Set.of();
        }
    }

    private boolean canRecommend(PostDto post, Item item, String viewerId, Set<String> friends) {
        if (item == null || post.authorId() == null || post.authorId().isBlank() || viewerId.equals(post.authorId())) {
            return false;
        }
        if (item.reason() == Reason.TASTE) {
            return tasteRatio > 0 && "PUBLIC".equals(post.privacy());
        }
        return friends.contains(post.authorId())
                && ("PUBLIC".equals(post.privacy()) || "FRIENDS".equals(post.privacy()));
    }

    private Set<String> seenIds(String userId) {
        Set<String> seen = redisTemplate.opsForSet().members(SEEN_KEY_PREFIX + userId);
        return seen == null ? Set.of() : seen;
    }

    private List<PostDto> rankFollowed(List<PostDto> fetched, Set<String> seen, Instant now) {
        // #208: only apply the 7-day unseen flop filter when at least one post in the pool is fresh;
        // otherwise keep all fetched posts ranked so stale feeds and pagination never collapse after markSeen.
        boolean hasFresh = fetched.stream()
                .anyMatch(post -> post.createdAt() == null
                        || Duration.between(post.createdAt(), now).compareTo(FLOP_AGE) < 0);
        return fetched.stream()
                .filter(post -> post.recommendationReason() != null || !hasFresh || !isFlopped(post, seen, now))
                .sorted(rankOrder(seen, now))
                .toList();
    }

    private Comparator<PostDto> rankOrder(Set<String> seen, Instant now) {
        return Comparator.comparingDouble((PostDto post) -> rankScore(post, seen, now)).reversed();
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
        if (post.recommendationReason() == Reason.FRIEND_RATED) {
            score *= friendBoost;
        }
        return seen.contains(post.id()) ? score * SEEN_PENALTY : score;
    }

    private Map<String, PostDto> fetchVisible(List<String> ids, String viewerId) {
        Map<String, PostDto> visible = new LinkedHashMap<>();
        for (int from = 0; from < ids.size(); from += CANDIDATE_POOL_SIZE) {
            // Keep the batch URL within the same bounds as the existing 200-ID feed read.
            List<String> batch = ids.subList(from, Math.min(from + CANDIDATE_POOL_SIZE, ids.size()));
            for (PostDto post : fetchPosts(batch, viewerId)) {
                visible.putIfAbsent(post.id(), post);
            }
        }
        return visible;
    }

    private List<PostDto> fetchPosts(List<String> postIds, String viewerId) {
        var response = postClient.getBatch(String.join(",", postIds), viewerId);
        if (response == null || response.data() == null) {
            return Collections.emptyList();
        }
        return response.data();
    }
}
