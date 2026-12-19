package com.socialapp.feed.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.dto.FeedReason;
import com.socialapp.feed.dto.PostDto;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads one page of the home feed.
 * <ol>
 *   <li>Collect candidate ids: the viewer's network, posts friends liked, recent PUBLIC reviews.</li>
 *   <li>Load them through post-service, which drops every post the viewer may not read.</li>
 *   <li>Label them ({@link FeedReason}) and rank them in one list ({@link FeedRanker}).</li>
 *   <li>Keep that order for the following pages ({@link FeedPageOrder}).</li>
 * </ol>
 * Candidate ids are only hints. post-service checks privacy and blocks on every read, and {@link #label} decides what
 * may enter the feed from outside the viewer's network (BR-09).
 * <p>
 * If post-service is down its fallback returns no posts, so the feed is temporarily empty instead of failing.
 */
@Service
@RequiredArgsConstructor
public class FeedQueryService {

    private static final String FEED_KEY_PREFIX = "feed:";
    private static final String SEEN_KEY_PREFIX = "feed:seen:";
    private static final Duration SEEN_TTL = Duration.ofDays(14);

    /** How many of the newest network posts a read is willing to rank. Also the size of one post-service batch. */
    private static final int CANDIDATE_POOL_SIZE = 200;
    private static final int DISCOVER_LIMIT = 30;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_MARK_SEEN_IDS = 100;
    private static final int GOOD_REVIEW_SCORE = 4;

    private final StringRedisTemplate redisTemplate;
    private final PostClient postClient;
    private final UserClient userClient;
    private final FriendLikes friendLikes;
    private final FeedRanker ranker;
    private final FeedPageOrder pageOrder;

    public List<PostDto> getFeed(String userId, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Invalid pagination parameters: page must be >= 0 and size must be between 1 and 100");
        }
        Set<String> friends = currentFriends(userId);
        if (page > 0) {
            try {
                FeedPageOrder.Order saved = pageOrder.get(userId, size);
                if (saved != null) {
                    return pageOrder.page(saved, page, size, ids -> reload(ids, saved.sources(), userId, friends));
                }
            } catch (DataAccessException | JsonProcessingException | IllegalArgumentException ignored) {
                // The stored order is optional: rank again below.
            }
        }
        Set<String> network = networkIds(userId);
        Map<String, FeedReason> sources = outsideSources(userId, network, friends);
        List<PostDto> ranked = rank(userId, network, sources, friends);
        if (page == 0) {
            // Later pages continue the order this page serves, even after posts are seen or liked.
            try {
                pageOrder.begin(userId, size, ranked, sources);
            } catch (DataAccessException | JsonProcessingException ignored) {
                pageOrder.clear(userId, size);
            }
        }
        return slice(ranked, page, size);
    }

    /** Candidates from outside the network, by source. A post friends liked stays FRIEND_LIKED when it is also recent. */
    private Map<String, FeedReason> outsideSources(String userId, Set<String> network, Set<String> friends) {
        Map<String, FeedReason> sources = new LinkedHashMap<>();
        friendLikes.likedBy(friends).forEach(id -> sources.put(id, FeedReason.FRIEND_LIKED));
        recentPublicReviewIds(userId).forEach(id -> sources.putIfAbsent(id, FeedReason.DISCOVER));
        sources.keySet().removeAll(network);
        return sources;
    }

    private List<PostDto> rank(String userId, Set<String> network, Map<String, FeedReason> sources, Set<String> friends) {
        var ids = new ArrayList<>(network);
        ids.addAll(sources.keySet());
        return ranker.rank(load(ids, sources, userId, friends).values(), seenIds(userId), Instant.now());
    }

    /** Posts of a later page. Their order is fixed, but access, friendship and friends' likes are checked again. */
    private Map<String, PostDto> reload(List<String> ids, Map<String, FeedReason> sources, String userId,
                                        Set<String> friends) {
        if (ids.stream().noneMatch(id -> sources.get(id) == FeedReason.FRIEND_LIKED)) {
            return load(ids, sources, userId, friends);
        }
        Set<String> liked = friendLikes.likedBy(friends);
        List<String> current = ids.stream()
                .filter(id -> sources.get(id) != FeedReason.FRIEND_LIKED || liked.contains(id))
                .toList();
        return load(current, sources, userId, friends);
    }

    private Map<String, PostDto> load(List<String> ids, Map<String, FeedReason> sources, String userId,
                                      Set<String> friends) {
        Map<String, PostDto> posts = new LinkedHashMap<>();
        for (int from = 0; from < ids.size(); from += CANDIDATE_POOL_SIZE) {
            List<String> batch = ids.subList(from, Math.min(from + CANDIDATE_POOL_SIZE, ids.size()));
            for (PostDto post : fetchPosts(batch, userId)) {
                PostDto labelled = label(post, sources.get(post.id()), userId, friends);
                if (labelled != null) {
                    posts.putIfAbsent(post.id(), labelled);
                }
            }
        }
        return posts;
    }

    /**
     * The post with its reason, or null when its source may not bring it into this viewer's feed.
     *
     * @param source null for a post from the viewer's network
     */
    private PostDto label(PostDto post, FeedReason source, String viewerId, Set<String> friends) {
        // BR-09: only PUBLIC posts may enter the feed from outside the viewer's network.
        if (source != null && (viewerId.equals(post.authorId()) || !"PUBLIC".equals(post.privacy()))) {
            return null;
        }
        boolean personal = post.pageId() == null || post.pageId().isBlank();
        if (personal && post.authorId() != null && friends.contains(post.authorId())) {
            return isGoodReview(post) ? post.withFeedReason(FeedReason.FRIEND_RATED) : post;
        }
        return source == null ? post : post.withFeedReason(source);
    }

    /** Uses the review's current score, so an edited review gains or loses the boost at once. */
    private boolean isGoodReview(PostDto post) {
        return "REVIEW".equals(post.postType()) && post.review() != null && post.review().authorScore() != null
                && post.review().authorScore() >= GOOD_REVIEW_SCORE;
    }

    private List<PostDto> slice(List<PostDto> ranked, int page, int size) {
        int from = (int) Math.min((long) page * size, ranked.size());
        int to = (int) Math.min((long) from + size, ranked.size());
        return ranked.subList(from, to);
    }

    /** Posts by the viewer, friends, followed users and followed Fanpages, newest first. */
    private Set<String> networkIds(String userId) {
        Set<String> ids = redisTemplate.opsForZSet().reverseRange(FEED_KEY_PREFIX + userId, 0, CANDIDATE_POOL_SIZE - 1);
        return ids == null ? Set.of() : ids;
    }

    private List<String> recentPublicReviewIds(String userId) {
        List<String> ids = postClient.getRecentPublicReviewIds(userId, DISCOVER_LIMIT);
        return ids == null ? List.of() : ids;
    }

    private Set<String> currentFriends(String viewerId) {
        // BR-09: when user-service cannot answer, its fallback gives no friends, so no post gets a friend label.
        List<String> friends = userClient.getFriendIds(viewerId);
        return friends == null ? Set.of() : Set.copyOf(friends);
    }

    private Set<String> seenIds(String userId) {
        Set<String> seen = redisTemplate.opsForSet().members(SEEN_KEY_PREFIX + userId);
        return seen == null ? Set.of() : seen;
    }

    private List<PostDto> fetchPosts(List<String> postIds, String viewerId) {
        var response = postClient.getBatch(String.join(",", postIds), viewerId);
        return response == null || response.data() == null ? List.of() : response.data();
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
}
