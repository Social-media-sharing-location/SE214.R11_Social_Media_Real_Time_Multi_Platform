package com.socialapp.feed.service;

import com.socialapp.common.event.FollowEvent;
import com.socialapp.common.event.FriendRequestEvent;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.feed.client.FanpageClient;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.dto.PageFollowerDto;
import com.socialapp.feed.dto.PostDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Each Feign client here (UserClient, FanpageClient) is wired
 * with a Resilience4j circuit breaker + fallback (see application.yml and the
 * *FallbackFactory classes in the client package) — a downstream failure never
 * throws here, it just resolves to an empty audience, so this class doesn't
 * need its own try/catch around these calls.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedFanoutService {

    private static final String FEED_KEY_PREFIX = "feed:";
    private static final int MAX_FEED_SIZE = 500;
    private static final int MEMBER_PAGE_SIZE = 1000;
    /** How many of the other person's newest readable posts a new follow or friendship pre-fills. */
    static final int BACKFILL_LIMIT = 20;

    private final StringRedisTemplate redisTemplate;
    private final FanpageClient fanpageClient;
    private final UserClient userClient;
    private final PostClient postClient;

    public void fanout(PostCreatedEvent event) {
        if (event.groupId() != null) {
            // Legacy group post (groups were removed from SE214 P0): there is no
            // membership source any more, so only the author's own feed gets it,
            // matching post-service's author-only read rule for these rows.
            pushToFeed(event.authorId(), event.postId());
        } else if (event.pageId() != null) {
            fanoutToPage(event);
        } else {
            fanoutPersonal(event);
        }
    }

    private void fanoutToPage(PostCreatedEvent event) {
        List<String> followerIds = fetchPageFollowerIds(event.pageId());
        for (String followerId : followerIds) {
            pushToFeed(followerId, event.postId());
        }
        pushToFeed(event.authorId(), event.postId());
    }

    /**
     * Friends receive PUBLIC and FRIENDS posts. Followers receive PUBLIC posts only:
     * a one-way follow never grants Friend access. Feed reads still re-check every
     * post with the viewer's identity, so this list is only a candidate audience.
     */
    private void fanoutPersonal(PostCreatedEvent event) {
        pushToFeed(event.authorId(), event.postId());

        boolean isPublic = "PUBLIC".equals(event.privacy());
        if (!isPublic && !"FRIENDS".equals(event.privacy())) {
            return;
        }
        Set<String> audience = new LinkedHashSet<>(fetchFriendIds(event.authorId()));
        if (isPublic) {
            audience.addAll(fetchFollowerIds(event.authorId()));
        }
        audience.remove(event.authorId());
        for (String userId : audience) {
            pushToFeed(userId, event.postId());
        }
    }

    public void backfillFollow(FollowEvent event) {
        backfill(event.followerId(), event.followeeId());
    }

    public void backfillFriendship(FriendRequestEvent event) {
        if ("ACCEPTED".equals(event.status())) {
            backfill(event.requesterId(), event.targetUserId());
            backfill(event.targetUserId(), event.requesterId());
        }
    }

    /**
     * Pre-fills the viewer's feed with the author's newest posts that post-service lets this
     * viewer read. Posts keep their own time as score, and posts already in the feed keep
     * their position.
     */
    private void backfill(String viewerId, String authorId) {
        if (viewerId == null || authorId == null || viewerId.equals(authorId)) {
            return;
        }
        var response = postClient.getRecentByAuthor(authorId, viewerId, BACKFILL_LIMIT);
        if (response == null || response.data() == null || response.data().isEmpty()) {
            return;
        }
        String key = FEED_KEY_PREFIX + viewerId;
        for (PostDto post : response.data()) {
            if (post.id() == null) {
                continue;
            }
            Instant posted = post.postedAt() != null ? post.postedAt() : Instant.now();
            redisTemplate.opsForZSet().addIfAbsent(key, post.id(), posted.toEpochMilli());
        }
        redisTemplate.opsForZSet().removeRange(key, 0, -(MAX_FEED_SIZE + 1));
    }

    /**
     * C-10: Evicts personal posts authored by {@code event.followeeId()} from {@code event.followerId()}'s
     * Redis feed when they unfollow, leaving Fanpage posts and other authors' posts intact.
     */
    public void evictUnfollow(FollowEvent event) {
        if (event == null || event.followerId() == null || event.followeeId() == null
                || event.followerId().equals(event.followeeId())) {
            return;
        }
        if (fetchFriendIds(event.followerId()).contains(event.followeeId())) {
            // Still friends: the friendship alone keeps these posts in the feed.
            return;
        }
        String key = FEED_KEY_PREFIX + event.followerId();
        Set<String> feedIds = redisTemplate.opsForZSet().range(key, 0, -1);
        if (feedIds == null || feedIds.isEmpty()) {
            return;
        }
        var response = postClient.getBatch(String.join(",", feedIds), event.followerId());
        if (response == null || response.data() == null || response.data().isEmpty()) {
            return;
        }
        List<String> toRemove = response.data().stream()
                .filter(post -> post.id() != null
                        && event.followeeId().equals(post.authorId())
                        && (post.pageId() == null || post.pageId().isBlank()))
                .map(PostDto::id)
                .toList();
        if (!toRemove.isEmpty()) {
            redisTemplate.opsForZSet().remove(key, toRemove.toArray());
        }
    }

    private void pushToFeed(String userId, String postId) {
        if (userId == null || postId == null) {
            return;
        }
        String key = FEED_KEY_PREFIX + userId;
        double score = Instant.now().toEpochMilli();
        redisTemplate.opsForZSet().add(key, postId, score);
        redisTemplate.opsForZSet().removeRange(key, 0, -(MAX_FEED_SIZE + 1));
    }

    private List<String> fetchPageFollowerIds(String pageId) {
        var followerIds = new ArrayList<String>();
        for (int page = 0; ; page++) {
            var response = fanpageClient.getFollowers(pageId, page, MEMBER_PAGE_SIZE);
            if (response == null || response.data() == null || response.data().content() == null) {
                return followerIds;
            }
            response.data().content().stream().map(PageFollowerDto::userId).forEach(followerIds::add);
            if (response.data().last() || response.data().content().isEmpty()) {
                return followerIds;
            }
        }
    }

    private List<String> fetchFriendIds(String userId) {
        List<String> friendIds = userClient.getFriendIds(userId);
        return friendIds == null ? Collections.emptyList() : friendIds;
    }

    private List<String> fetchFollowerIds(String userId) {
        List<String> followerIds = userClient.getFollowerIds(userId);
        return followerIds == null ? Collections.emptyList() : followerIds;
    }
}
