package com.socialapp.feed.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.client.UserClientFallbackFactory;
import com.socialapp.feed.controller.FeedController;
import com.socialapp.feed.dto.FeedRecommendations.Item;
import com.socialapp.feed.dto.PostDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;

import static com.socialapp.feed.dto.FeedRecommendations.Reason.FRIEND_RATED;
import static com.socialapp.feed.dto.FeedRecommendations.Reason.TASTE;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FeedReadAcceptanceTest {

    private static final String VIEWER = "viewer";
    private static final String AUTHOR = "review-author";

    private final Map<String, String> stored = new HashMap<>();
    private final Map<String, PostDto> visible = new HashMap<>();
    private final Set<String> followed = new LinkedHashSet<>();
    private final Instant now = Instant.now();

    private final FeedRecommendationCache recommendations = mock(FeedRecommendationCache.class);
    private final UserClient users = mock(UserClient.class);
    private ValueOperations<String, String> values;
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        SetOperations<String, String> seen = mock(SetOperations.class);
        ZSetOperations<String, String> pool = mock(ZSetOperations.class);
        var posts = mock(PostClient.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> stored.get(call.<String>getArgument(0)));
        doAnswer(call -> {
            stored.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), any(Duration.class));
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> stored.putIfAbsent(call.getArgument(0), call.getArgument(1)) == null);
        when(redis.delete(anyString())).thenAnswer(call -> stored.remove(call.<String>getArgument(0)) != null);
        when(redis.opsForSet()).thenReturn(seen);
        when(redis.opsForZSet()).thenReturn(pool);
        when(pool.reverseRange("feed:" + VIEWER, 0, 199)).thenReturn(followed);
        when(posts.getBatch(anyString(), eq(VIEWER))).thenAnswer(call ->
                ApiResponse.success(Arrays.stream(call.<String>getArgument(0).split(","))
                        .map(visible::get).filter(Objects::nonNull).toList()));

        var feed = new FeedQueryService(redis, posts, recommendations,
                new FeedPageOrder(redis, new ObjectMapper()), 0.30, 1.5, users);
        mvc = MockMvcBuilders.standaloneSetup(new FeedController(feed))
                .addFilters(new HeaderAuthFilter())
                .build();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 20})
    void recommendationsArrivingAfterPageZeroDoNotCauseDuplicatesOrGaps(int size) throws Exception {
        List<String> ordinaryIds = IntStream.range(0, 2 * size + 1).mapToObj(i -> "ordinary-" + i).toList();
        for (int i = 0; i < ordinaryIds.size(); i++) {
            addPost(ordinaryIds.get(i), "followed", now.minusSeconds(120L * i), true);
        }
        List<Item> lateItems = IntStream.range(0, 6).mapToObj(i -> {
            String id = "late-" + i;
            addPost(id, i == 0 ? AUTHOR : "stranger", now.minusSeconds(60L * i), false);
            return new Item(id, i == 0 ? FRIEND_RATED : TASTE, 5);
        }).toList();
        when(users.getFriendIds(VIEWER)).thenReturn(List.of(AUTHOR));
        when(recommendations.get(VIEWER)).thenReturn(List.of());

        expectIds(0, size, ordinaryIds.subList(0, size));
        when(recommendations.get(VIEWER)).thenReturn(lateItems);
        expectIds(1, size, ordinaryIds.subList(size, 2 * size));
        expectIds(2, size, ordinaryIds.subList(2 * size, ordinaryIds.size()));
        expectIds(3, size, List.of());
    }

    @Test
    void pageOneWithoutStoredOrderUsesOrdinaryFeedEvenWhenRecommendationsAreAvailable() throws Exception {
        addPost("first", "followed", now, true);
        addPost("second", "followed", now.minusSeconds(120), true);
        addPost("recommended", "stranger", now, false);
        when(recommendations.get(VIEWER)).thenReturn(List.of(new Item("recommended", TASTE, 5)));

        expectIds(1, 1, List.of("second"));
        verifyNoInteractions(recommendations);
    }

    @Test
    void orderReadFailureUsesOrdinaryFeedWithoutBuildingAnotherOrder() throws Exception {
        addPost("first", "followed", now, true);
        addPost("second", "followed", now.minusSeconds(120), true);
        when(values.get("feed:order:" + VIEWER + ":1"))
                .thenThrow(new RedisConnectionFailureException("order store unavailable"));

        expectIds(1, 1, List.of("second"));
        verifyNoInteractions(recommendations);
    }

    @Test
    void unfriendedReviewsLoseTheirLabelScoreAndBoostOnPageZero() throws Exception {
        addPost("ordinary", "followed", now, true);
        addPost("followed-review", AUTHOR, now.minusSeconds(600), true);
        addPost("recommendation-only-review", AUTHOR, now.minusSeconds(1200), false);
        when(recommendations.get(VIEWER)).thenReturn(List.of(
                new Item("followed-review", FRIEND_RATED, 5),
                new Item("recommendation-only-review", FRIEND_RATED, 5)));
        when(users.getFriendIds(VIEWER)).thenReturn(List.of(AUTHOR), List.of());

        expectIds(0, 20, List.of("followed-review", "recommendation-only-review", "ordinary"))
                .andExpect(jsonPath("$.data[0].recommendationReason").value("FRIEND_RATED"))
                .andExpect(jsonPath("$.data[0].authorScore").value(5));
        expectIds(0, 20, List.of("ordinary", "followed-review"))
                .andExpect(jsonPath("$.data[1].recommendationReason").doesNotExist())
                .andExpect(jsonPath("$.data[1].authorScore").doesNotExist());
        verify(users, times(2)).getFriendIds(VIEWER);
    }

    @Test
    void unfriendedReviewsInStoredOrderKeepOnlyVisibleFollowedPostsWithoutLabels() throws Exception {
        addPost("ordinary", "followed", now, true);
        addPost("recommendation-only-review", AUTHOR, now.minus(Duration.ofHours(3)), false);
        addPost("followed-review", AUTHOR, now.minus(Duration.ofHours(4)), true);
        when(recommendations.get(VIEWER)).thenReturn(List.of(
                new Item("recommendation-only-review", FRIEND_RATED, 5),
                new Item("followed-review", FRIEND_RATED, 4)));
        when(users.getFriendIds(VIEWER)).thenReturn(List.of(AUTHOR), List.of());

        expectIds(0, 1, List.of("ordinary"));
        expectIds(1, 1, List.of("followed-review"))
                .andExpect(jsonPath("$.data[0].recommendationReason").doesNotExist())
                .andExpect(jsonPath("$.data[0].authorScore").doesNotExist());
        verify(users, times(2)).getFriendIds(VIEWER);
        expectIds(2, 1, List.of());
    }

    @Test
    void userServiceOutageReturnsOkWithoutFriendLabelsAndPreservesTasteRecommendations() throws Exception {
        addPost("followed-review", AUTHOR, now, true);
        addPost("recommendation-only-review", AUTHOR, now, false);
        addPost("taste-review", "stranger", now, false);
        when(recommendations.get(VIEWER)).thenReturn(List.of(
                new Item("followed-review", FRIEND_RATED, 5),
                new Item("recommendation-only-review", FRIEND_RATED, 4),
                new Item("taste-review", TASTE, 5)));
        var fallback = new UserClientFallbackFactory().create(new TimeoutException());
        when(users.getFriendIds(VIEWER)).thenAnswer(call -> fallback.getFriendIds(VIEWER));

        expectIds(0, 20, List.of("followed-review", "taste-review"))
                .andExpect(jsonPath("$.data[0].recommendationReason").doesNotExist())
                .andExpect(jsonPath("$.data[0].authorScore").doesNotExist())
                .andExpect(jsonPath("$.data[1].recommendationReason").value("TASTE"));
        verify(users).getFriendIds(VIEWER);
    }

    private ResultActions expectIds(int page, int size, List<String> ids) throws Exception {
        return mvc.perform(get("/api/feed/me").param("page", String.valueOf(page)).param("size", String.valueOf(size))
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", is(ids)));
    }

    private void addPost(String id, String author, Instant time, boolean inFollowedPool) {
        visible.put(id, new PostDto(id, author, "content", List.of(), "PUBLIC", List.of(), null, null,
                null, 0, 0, false, 0, time));
        if (inFollowedPool) {
            followed.add(id);
        }
    }
}
