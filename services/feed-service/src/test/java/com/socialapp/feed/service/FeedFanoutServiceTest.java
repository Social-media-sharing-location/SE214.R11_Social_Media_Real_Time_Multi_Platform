package com.socialapp.feed.service;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.event.FollowEvent;
import com.socialapp.common.event.FriendRequestEvent;
import com.socialapp.feed.client.FanpageClient;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.dto.PostDto;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.dto.PageFollowerDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for FeedFanoutService — pins down which users' feed:{userId}
 * ZSETs receive a postId add() call for each PostCreatedEvent shape (group
 * post, page post, personal post at each privacy level), and confirms the
 * fallback-factory-driven "empty audience" case never throws.
 */
@ExtendWith(MockitoExtension.class)
class FeedFanoutServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ZSetOperations<String, String> zSetOperations;
    @Mock
    private FanpageClient fanpageClient;
    @Mock
    private UserClient userClient;
    @Mock
    private PostClient postClient;

    private FeedFanoutService feedFanoutService;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);
        feedFanoutService = new FeedFanoutService(redisTemplate, fanpageClient, userClient, postClient);
    }

    private static PostCreatedEvent groupEvent(String postId, String authorId, String groupId) {
        return new PostCreatedEvent(postId, authorId, groupId, null, "PUBLIC", Instant.now());
    }

    private static PostCreatedEvent pageEvent(String postId, String authorId, String pageId) {
        return new PostCreatedEvent(postId, authorId, null, pageId, "PUBLIC", Instant.now());
    }

    private static PostCreatedEvent personalEvent(String postId, String authorId, String privacy) {
        return new PostCreatedEvent(postId, authorId, null, null, privacy, Instant.now());
    }

    private static ApiResponse<PageResponse<PageFollowerDto>> followersResponse(List<String> userIds) {
        List<PageFollowerDto> followers = userIds.stream().map(PageFollowerDto::new).toList();
        PageResponse<PageFollowerDto> page = new PageResponse<>(followers, 0, followers.size(), followers.size(), 1, true);
        return ApiResponse.success(page);
    }

    // ---------- legacy group posts (groups removed from P0) ----------

    @Test
    void fanout_legacyGroupPost_pushesOnlyToAuthor() {
        PostCreatedEvent event = groupEvent("post1", "author1", "group1");

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(anyString(), anyString(), anyDouble());
        verifyNoInteractions(fanpageClient, userClient);
    }

    // ---------- page posts ----------

    @Test
    void fanout_pagePost_pushesToEveryFollowerAndAlwaysToAuthor() {
        PostCreatedEvent event = pageEvent("post1", "author1", "page1");
        when(fanpageClient.getFollowers(eq("page1"), anyInt(), anyInt()))
                .thenReturn(followersResponse(List.of("follower1", "follower2")));

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:follower1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:follower2"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verifyNoInteractions(userClient);
    }

    @Test
    void fanout_pagePost_authorNotAFollower_stillReceivesPost() {
        PostCreatedEvent event = pageEvent("post1", "author1", "page1");
        when(fanpageClient.getFollowers(eq("page1"), anyInt(), anyInt()))
                .thenReturn(followersResponse(List.of("follower1")));

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:follower1"), eq("post1"), anyDouble());
    }

    @Test
    void fanout_pagePost_emptyFollowerList_stillPushesToAuthorOnly() {
        PostCreatedEvent event = pageEvent("post1", "author1", "page1");
        when(fanpageClient.getFollowers(eq("page1"), anyInt(), anyInt())).thenReturn(followersResponse(Collections.emptyList()));

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations, never()).add(eq("feed:follower1"), any(), anyDouble());
    }

    @Test
    void fanout_pagePost_readsEveryPageOfFollowers() {
        when(fanpageClient.getFollowers("page1", 0, 1000)).thenReturn(followersPage("follower1", false));
        when(fanpageClient.getFollowers("page1", 1, 1000)).thenReturn(followersPage("follower2", false));
        when(fanpageClient.getFollowers("page1", 2, 1000)).thenReturn(followersPage("follower3", true));

        feedFanoutService.fanout(pageEvent("post1", "author1", "page1"));

        for (String user : List.of("follower1", "follower2", "follower3", "author1")) {
            verify(zSetOperations).add(eq("feed:" + user), eq("post1"), anyDouble());
        }
    }

    private static ApiResponse<PageResponse<PageFollowerDto>> followersPage(String userId, boolean last) {
        return ApiResponse.success(new PageResponse<>(List.of(new PageFollowerDto(userId)), 0, 1000, 2500, 3, last));
    }

    // ---------- personal posts ----------

    @Test
    void fanout_personalPost_public_pushesToAuthorAndAllFriends() {
        PostCreatedEvent event = personalEvent("post1", "author1", "PUBLIC");
        when(userClient.getFriendIds("author1")).thenReturn(List.of("friend1", "friend2"));

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:friend1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:friend2"), eq("post1"), anyDouble());
        verifyNoInteractions(fanpageClient);
    }

    @Test
    void fanout_personalPost_friends_pushesToAuthorAndAllFriends() {
        PostCreatedEvent event = personalEvent("post1", "author1", "FRIENDS");
        when(userClient.getFriendIds("author1")).thenReturn(List.of("friend1"));

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:friend1"), eq("post1"), anyDouble());
    }

    @Test
    void fanout_personalPost_private_pushesOnlyToAuthorAndNeverCallsFriendIds() {
        PostCreatedEvent event = personalEvent("post1", "author1", "PRIVATE");

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations, never()).add(eq("feed:friend1"), any(), anyDouble());
        verify(userClient, never()).getFriendIds(any());
        verifyNoInteractions(fanpageClient);
        // exactly one add() call total — nobody else's feed touched.
        verify(zSetOperations).add(anyString(), anyString(), anyDouble());
    }

    @Test
    void fanout_personalPost_public_emptyFriendList_pushesOnlyToAuthorButStillCallsClient() {
        PostCreatedEvent event = personalEvent("post1", "author1", "PUBLIC");
        when(userClient.getFriendIds("author1")).thenReturn(Collections.emptyList());

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(anyString(), anyString(), anyDouble());
    }

    // ---------- one-way follow ----------

    @Test
    void fanout_personalPost_public_reachesFollowersWithoutBeingFriends() {
        when(userClient.getFriendIds("author1")).thenReturn(List.of("friend1"));
        when(userClient.getFollowerIds("author1")).thenReturn(List.of("follower1", "friend1"));

        feedFanoutService.fanout(personalEvent("post1", "author1", "PUBLIC"));

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:friend1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(eq("feed:follower1"), eq("post1"), anyDouble());
        // friend1 also follows: still pushed exactly once.
        verify(zSetOperations, org.mockito.Mockito.times(3)).add(anyString(), anyString(), anyDouble());
    }

    @Test
    void fanout_personalPost_friends_neverReachesFollowOnlyUsers() {
        when(userClient.getFriendIds("author1")).thenReturn(List.of("friend1"));

        feedFanoutService.fanout(personalEvent("post1", "author1", "FRIENDS"));

        verify(zSetOperations).add(eq("feed:friend1"), eq("post1"), anyDouble());
        verify(zSetOperations, never()).add(eq("feed:follower1"), any(), anyDouble());
        verify(userClient, never()).getFollowerIds(any());
    }

    @Test
    void fanout_personalPost_private_neverReachesFollowers() {
        feedFanoutService.fanout(personalEvent("post1", "author1", "PRIVATE"));

        verify(userClient, never()).getFollowerIds(any());
        verify(zSetOperations).add(anyString(), anyString(), anyDouble());
    }

    @Test
    void fanout_personalPost_public_followerFallbackNull_stillReachesFriends() {
        when(userClient.getFriendIds("author1")).thenReturn(List.of("friend1"));
        when(userClient.getFollowerIds("author1")).thenReturn(null);

        feedFanoutService.fanout(personalEvent("post1", "author1", "PUBLIC"));

        verify(zSetOperations).add(eq("feed:friend1"), eq("post1"), anyDouble());
    }

    private static PostDto post(String id, Instant createdAt) {
        return new PostDto(id, "author1", "c", List.of(), "PUBLIC", List.of(), null, null, null,
                0, 0, false, 0, createdAt);
    }

    @Test
    void backfillFollow_addsOnlyPostsPostServiceAllowsAtTheirCreationTime() {
        Instant created = Instant.parse("2026-11-20T10:00:00Z");
        when(postClient.getRecentByAuthor("author1", "follower1", FeedFanoutService.BACKFILL_LIMIT))
                .thenReturn(ApiResponse.success(List.of(post("public-1", created))));

        feedFanoutService.backfillFollow(new FollowEvent("follower1", "author1", Instant.now()));

        verify(zSetOperations).addIfAbsent("feed:follower1", "public-1", (double) created.toEpochMilli());
        verify(zSetOperations).removeRange("feed:follower1", 0, -501);
    }

    @Test
    void backfillFollow_nothingReadable_touchesNoFeed() {
        when(postClient.getRecentByAuthor(any(), any(), anyInt())).thenReturn(ApiResponse.success(List.of()));

        feedFanoutService.backfillFollow(new FollowEvent("follower1", "author1", Instant.now()));

        verifyNoInteractions(zSetOperations);
    }

    @Test
    void backfillFollow_selfFollowOrMissingIds_isIgnored() {
        feedFanoutService.backfillFollow(new FollowEvent("user1", "user1", Instant.now()));
        feedFanoutService.backfillFollow(new FollowEvent(null, "user1", Instant.now()));

        verifyNoInteractions(postClient, zSetOperations);
    }

    @Test
    void backfillFriendship_fillsBothFeedsOnlyOnceAccepted() {
        Instant created = Instant.parse("2026-11-20T10:00:00Z");
        feedFanoutService.backfillFriendship(new FriendRequestEvent("a", "b", "PENDING", Instant.now()));
        verifyNoInteractions(postClient);

        when(postClient.getRecentByAuthor("b", "a", FeedFanoutService.BACKFILL_LIMIT))
                .thenReturn(ApiResponse.success(List.of(post("from-b", created))));
        when(postClient.getRecentByAuthor("a", "b", FeedFanoutService.BACKFILL_LIMIT))
                .thenReturn(ApiResponse.success(List.of(post("from-a", created))));
        feedFanoutService.backfillFriendship(new FriendRequestEvent("a", "b", "ACCEPTED", Instant.now()));

        verify(zSetOperations).addIfAbsent("feed:a", "from-b", (double) created.toEpochMilli());
        verify(zSetOperations).addIfAbsent("feed:b", "from-a", (double) created.toEpochMilli());
    }

    @Test
    void fanout_personalPost_public_nullFriendListFromFallback_doesNotThrow() {
        PostCreatedEvent event = personalEvent("post1", "author1", "PUBLIC");
        when(userClient.getFriendIds("author1")).thenReturn(null);

        feedFanoutService.fanout(event);

        verify(zSetOperations).add(eq("feed:author1"), eq("post1"), anyDouble());
        verify(zSetOperations).add(anyString(), anyString(), anyDouble());
    }

    @Test
    void evictUnfollow_removesOnlyFolloweesPersonalPostsFromFollowersFeed() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        when(zSetOperations.range("feed:follower1", 0, -1))
                .thenReturn(new java.util.LinkedHashSet<>(List.of("p-followee", "p-page", "p-other")));
        PostDto followeePersonal = new PostDto("p-followee", "author1", "hi", List.of(), "PUBLIC",
                List.of(), null, null, null, 0, 0, false, 0, now);
        PostDto followeeFanpage = new PostDto("p-page", "author1", "promo", List.of(), "PUBLIC",
                List.of(), null, "page-1", null, 0, 0, false, 0, now);
        PostDto otherAuthor = new PostDto("p-other", "author2", "yo", List.of(), "PUBLIC",
                List.of(), null, null, null, 0, 0, false, 0, now);
        when(postClient.getBatch("p-followee,p-page,p-other", "follower1"))
                .thenReturn(ApiResponse.success(List.of(followeePersonal, followeeFanpage, otherAuthor)));

        feedFanoutService.evictUnfollow(new FollowEvent("follower1", "author1", now));

        verify(zSetOperations).remove("feed:follower1", (Object[]) new String[]{"p-followee"});
    }

    @Test
    void evictUnfollow_keepsThePostsOfSomeoneWhoIsStillAFriend() {
        when(userClient.getFriendIds("follower1")).thenReturn(List.of("author1"));

        feedFanoutService.evictUnfollow(new FollowEvent("follower1", "author1", Instant.now()));

        verifyNoInteractions(postClient, zSetOperations);
    }

    @Test
    void evictUnfollow_emptyFeedOrInvalidEvent_isNoOp() {
        feedFanoutService.evictUnfollow(new FollowEvent("u1", "u1", Instant.now()));
        when(zSetOperations.range("feed:follower1", 0, -1)).thenReturn(Collections.emptySet());
        feedFanoutService.evictUnfollow(new FollowEvent("follower1", "author1", Instant.now()));

        verifyNoInteractions(postClient);
        verify(zSetOperations, never()).remove(anyString(), any());
    }
}
