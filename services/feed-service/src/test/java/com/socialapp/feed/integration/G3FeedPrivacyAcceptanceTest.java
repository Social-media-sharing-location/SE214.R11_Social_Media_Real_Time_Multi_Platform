package com.socialapp.feed.integration;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.feed.client.FanpageClient;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.controller.FeedController;
import com.socialapp.feed.dto.PostDto;
import com.socialapp.feed.service.FeedFanoutService;
import com.socialapp.feed.service.FeedPageOrder;
import com.socialapp.feed.service.FeedQueryService;
import com.socialapp.feed.service.FeedRanker;
import com.socialapp.feed.service.FriendLikes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-40 (Issue #81) AC3: Feed fanout &amp; read-time privacy enforcement for FRIENDS posts
 * across Guest, Stranger, Follow-only, Blocked, Friend, and Author.
 */
class G3FeedPrivacyAcceptanceTest {

    private static final String FRIENDS_REVIEW = "se214-40-friends-review";
    private static final String AUTHOR = "g3-author";
    private static final String FRIEND = "g3-friend";
    private static final String FOLLOW_ONLY = "g3-follower";
    private static final String STRANGER = "g3-stranger";
    private static final String BLOCKED = "g3-blocked";

    private StringRedisTemplate redisTemplate;
    private ZSetOperations<String, String> zSetOps;
    private SetOperations<String, String> setOps;
    private PostClient postClient;
    private UserClient userClient;
    private FeedFanoutService fanoutService;
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        zSetOps = mock(ZSetOperations.class);
        setOps = mock(SetOperations.class);
        postClient = mock(PostClient.class);
        userClient = mock(UserClient.class);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members(anyString())).thenReturn(Set.of());

        fanoutService = new FeedFanoutService(redisTemplate, mock(FanpageClient.class), userClient, postClient);
        FeedQueryService queryService = new FeedQueryService(redisTemplate, postClient, userClient,
                mock(FriendLikes.class), new FeedRanker(1.5, 0.8, 0.5), mock(FeedPageOrder.class));
        mvc = MockMvcBuilders.standaloneSetup(new FeedController(queryService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new HeaderAuthFilter())
                .build();
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void ac3_friendsReviewNeverLeaksToGuestStrangerFollowOnlyOrBlockedInFanoutOrFeedQuery() throws Exception {
        // 1. Fanout on write: FRIENDS post goes ONLY to Author and ACCEPTED Friend, NEVER to Follow-only or Stranger.
        when(userClient.getFriendIds(AUTHOR)).thenReturn(List.of(FRIEND));
        when(userClient.getFollowerIds(AUTHOR)).thenReturn(List.of(FOLLOW_ONLY));

        fanoutService.fanout(new PostCreatedEvent(
                FRIENDS_REVIEW, AUTHOR, null, null, "FRIENDS", Instant.parse("2026-11-27T10:00:00Z")));

        verify(zSetOps).add(eq("feed:" + AUTHOR), eq(FRIENDS_REVIEW), anyDouble());
        verify(zSetOps).add(eq("feed:" + FRIEND), eq(FRIENDS_REVIEW), anyDouble());
        verify(zSetOps, never()).add(eq("feed:" + FOLLOW_ONLY), anyString(), anyDouble());
        verify(zSetOps, never()).add(eq("feed:" + STRANGER), anyString(), anyDouble());
        verify(zSetOps, never()).add(eq("feed:" + BLOCKED), anyString(), anyDouble());

        // 2. Guest hitting /api/feed/me -> 401 UNAUTHENTICATED.
        mvc.perform(get("/api/feed/me")).andExpect(status().isUnauthorized());

        // 3. Even if a stale ID sits in Redis ZSET, read-time re-verification drops FRIENDS REVIEW for
        //    Stranger, Follow-only, and Blocked, while keeping it for Friend and Author.
        PostDto friendsReviewDto = new PostDto(
                FRIENDS_REVIEW, AUTHOR, "Review bạn bè SE214-40", List.of(), "FRIENDS",
                List.of(), null, null, null, 0, 0, false, 0, Instant.now().minusSeconds(60));

        for (String viewer : List.of(STRANGER, FOLLOW_ONLY, BLOCKED, FRIEND, AUTHOR)) {
            when(zSetOps.reverseRange(eq("feed:" + viewer), eq(0L), anyLong()))
                    .thenReturn(new LinkedHashSet<>(List.of(FRIENDS_REVIEW)));
        }
        when(postClient.getBatch(FRIENDS_REVIEW, STRANGER)).thenReturn(ApiResponse.success(List.of()));
        when(postClient.getBatch(FRIENDS_REVIEW, FOLLOW_ONLY)).thenReturn(ApiResponse.success(List.of()));
        when(postClient.getBatch(FRIENDS_REVIEW, BLOCKED)).thenReturn(ApiResponse.success(List.of()));
        when(postClient.getBatch(FRIENDS_REVIEW, FRIEND)).thenReturn(ApiResponse.success(List.of(friendsReviewDto)));
        when(postClient.getBatch(FRIENDS_REVIEW, AUTHOR)).thenReturn(ApiResponse.success(List.of(friendsReviewDto)));

        for (String denied : List.of(STRANGER, FOLLOW_ONLY, BLOCKED)) {
            mvc.perform(get("/api/feed/me").header("X-User-Id", denied).header("X-User-Roles", "USER"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(0));
        }
        for (String allowed : List.of(FRIEND, AUTHOR)) {
            mvc.perform(get("/api/feed/me").header("X-User-Id", allowed).header("X-User-Roles", "USER"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0].id").value(FRIENDS_REVIEW));
        }
    }
}
