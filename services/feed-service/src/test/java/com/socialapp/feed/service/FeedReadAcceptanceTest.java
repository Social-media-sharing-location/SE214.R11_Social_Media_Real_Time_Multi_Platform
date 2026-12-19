package com.socialapp.feed.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.client.UserClientFallbackFactory;
import com.socialapp.feed.controller.FeedController;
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
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Reads the feed through its HTTP endpoint, with an in-memory Redis and post-service. */
class FeedReadAcceptanceTest {

    private static final String VIEWER = "viewer";
    private static final String FRIEND = "friend";
    private static final String STRANGER = "stranger";

    private final Map<String, String> stored = new HashMap<>();
    private final Map<String, PostDto> visible = new HashMap<>();
    private final Set<String> network = new LinkedHashSet<>();
    private final Set<String> seen = new HashSet<>();
    private final List<String> recentPublic = new java.util.ArrayList<>();
    /** friend id -> posts that friend likes */
    private final Map<String, List<String>> likes = new LinkedHashMap<>();
    private final Instant now = Instant.now();

    private final UserClient users = mock(UserClient.class);
    private ValueOperations<String, String> values;
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        SetOperations<String, String> seenIds = mock(SetOperations.class);
        ZSetOperations<String, String> pool = mock(ZSetOperations.class);
        var posts = mock(PostClient.class);
        var friendLikes = mock(FriendLikes.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> stored.get(call.<String>getArgument(0)));
        doAnswer(call -> {
            stored.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), any(Duration.class));
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> stored.putIfAbsent(call.getArgument(0), call.getArgument(1)) == null);
        when(redis.delete(anyString())).thenAnswer(call -> stored.remove(call.<String>getArgument(0)) != null);
        when(redis.opsForSet()).thenReturn(seenIds);
        when(seenIds.members("feed:seen:" + VIEWER)).thenReturn(seen);
        when(redis.opsForZSet()).thenReturn(pool);
        when(pool.reverseRange("feed:" + VIEWER, 0, 199)).thenReturn(network);
        when(posts.getBatch(anyString(), eq(VIEWER))).thenAnswer(call ->
                ApiResponse.success(Arrays.stream(call.<String>getArgument(0).split(","))
                        .map(visible::get).filter(Objects::nonNull).toList()));
        when(posts.getRecentPublicReviewIds(eq(VIEWER), anyInt())).thenReturn(recentPublic);
        when(friendLikes.likedBy(anyCollection())).thenAnswer(call -> {
            var liked = new LinkedHashSet<String>();
            call.<Collection<String>>getArgument(0).forEach(id -> liked.addAll(likes.getOrDefault(id, List.of())));
            return liked;
        });
        when(users.getFriendIds(VIEWER)).thenReturn(List.of(FRIEND));

        var feed = new FeedQueryService(redis, posts, users, friendLikes, new FeedRanker(1.5, 0.8, 0.5),
                new FeedPageOrder(redis, new ObjectMapper()));
        mvc = MockMvcBuilders.standaloneSetup(new FeedController(feed))
                .addFilters(new HeaderAuthFilter())
                .build();
    }

    @Test
    void allSourcesShareOneListWithTheirLabels() throws Exception {
        inNetwork(post("network", "followed", "PUBLIC", null));
        inNetwork(post("friend-review", FRIEND, "FRIENDS", 5));
        add(post("liked", STRANGER, "PUBLIC", null));
        likes.put(FRIEND, List.of("liked"));
        add(post("discover", STRANGER, "PUBLIC", 3));
        recentPublic.addAll(List.of("discover", "liked", "network"));

        expectIds(0, 20, List.of("friend-review", "network", "liked", "discover"))
                .andExpect(jsonPath("$.data[0].feedReason").value("FRIEND_RATED"))
                .andExpect(jsonPath("$.data[1].feedReason").doesNotExist())
                .andExpect(jsonPath("$.data[2].feedReason").value("FRIEND_LIKED"))
                .andExpect(jsonPath("$.data[3].feedReason").value("DISCOVER"));
    }

    @Test
    void aNewUserWithoutFriendsStillGetsPublicReviews() throws Exception {
        when(users.getFriendIds(VIEWER)).thenReturn(List.of());
        add(post("discover", STRANGER, "PUBLIC", 4));
        recentPublic.add("discover");

        expectIds(0, 20, List.of("discover"));
    }

    @Test
    void nonPublicAndOwnPostsNeverEnterFromOutsideTheNetwork() throws Exception {
        add(post("friends-review", STRANGER, "FRIENDS", 5));
        add(post("friends-share", STRANGER, "FRIENDS", null));
        add(post("own", VIEWER, "PUBLIC", 5));
        likes.put(FRIEND, List.of("friends-review", "friends-share", "own"));
        recentPublic.addAll(List.of("friends-review", "own"));

        expectIds(0, 20, List.of());
    }

    @Test
    void anUnlikedPostLeavesTheFeedOrLosesItsLabelWhenItHasAnotherSource() throws Exception {
        add(post("only-liked", STRANGER, "PUBLIC", null));
        add(post("also-recent", STRANGER, "PUBLIC", 4));
        recentPublic.add("also-recent");
        likes.put(FRIEND, List.of("only-liked", "also-recent"));
        expectIds(0, 20, List.of("also-recent", "only-liked"));

        likes.clear();

        expectIds(0, 20, List.of("also-recent"))
                .andExpect(jsonPath("$.data[0].feedReason").value("DISCOVER"));
    }

    @Test
    void unfriendingDropsTheirLikesLabelsAndFriendsOnlyPostsOnTheNextPageToo() throws Exception {
        inNetwork(post("first", "followed", "PUBLIC", null, 0));
        inNetwork(post("friends-only", FRIEND, "FRIENDS", 5, 20));
        inNetwork(post("public-review", FRIEND, "PUBLIC", 5, 30));
        add(post("liked", STRANGER, "PUBLIC", null, 40));
        likes.put(FRIEND, List.of("liked"));
        expectIds(0, 1, List.of("first"));

        when(users.getFriendIds(VIEWER)).thenReturn(List.of());
        visible.remove("friends-only");

        expectIds(1, 1, List.of("public-review")).andExpect(jsonPath("$.data[0].feedReason").doesNotExist());
        expectIds(2, 1, List.of());
        expectIds(0, 20, List.of("first", "public-review"));
    }

    @Test
    void theFriendBoostFollowsTheCurrentReviewScore() throws Exception {
        inNetwork(post("review", FRIEND, "PUBLIC", 5, 10));
        inNetwork(post("newer", "followed", "PUBLIC", null, 9));
        expectIds(0, 20, List.of("review", "newer"));

        add(post("review", FRIEND, "PUBLIC", 2, 10));

        expectIds(0, 20, List.of("newer", "review")).andExpect(jsonPath("$.data[1].feedReason").doesNotExist());
    }

    @Test
    void aBlockedAuthorDisappearsFromTheStoredOrderAndTheNextPageStillFills() throws Exception {
        for (int i = 0; i < 4; i++) {
            inNetwork(post("p" + i, "followed", "PUBLIC", null, i));
        }
        expectIds(0, 2, List.of("p0", "p1"));

        visible.remove("p2");

        expectIds(1, 2, List.of("p3"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 20})
    void newCandidatesAndSeenPostsDoNotCauseDuplicatesOrGapsWhileScrolling(int size) throws Exception {
        List<String> ids = IntStream.range(0, 2 * size + 1).mapToObj(i -> "p" + i).toList();
        for (int i = 0; i < ids.size(); i++) {
            inNetwork(post(ids.get(i), "followed", "PUBLIC", null, i));
        }

        expectIds(0, size, ids.subList(0, size));
        seen.addAll(ids.subList(0, size));
        add(post("late", STRANGER, "PUBLIC", 5, 0));
        recentPublic.add("late");
        expectIds(1, size, ids.subList(size, 2 * size));
        expectIds(2, size, ids.subList(2 * size, ids.size()));
        expectIds(3, size, List.of());
    }

    @Test
    void aFailingOrderStoreStillServesLaterPages() throws Exception {
        inNetwork(post("first", "followed", "PUBLIC", null, 0));
        inNetwork(post("second", "followed", "PUBLIC", null, 2));
        when(values.get("feed:order:" + VIEWER + ":1"))
                .thenThrow(new RedisConnectionFailureException("order store unavailable"));

        expectIds(1, 1, List.of("second"));
    }

    @Test
    void anUnreadableStoredOrderIsIgnored() throws Exception {
        inNetwork(post("first", "followed", "PUBLIC", null, 0));
        inNetwork(post("second", "followed", "PUBLIC", null, 2));
        stored.put("feed:order:" + VIEWER + ":1", "{\"id\":\"old\",\"ids\":[\"first\"],\"recommendations\":{}}");

        expectIds(1, 1, List.of("second"));
    }

    @Test
    void aUserServiceOutageKeepsTheFeedWithoutFriendLabels() throws Exception {
        inNetwork(post("friend-review", FRIEND, "PUBLIC", 5));
        add(post("liked", STRANGER, "PUBLIC", null));
        likes.put(FRIEND, List.of("liked"));
        var fallback = new UserClientFallbackFactory().create(new TimeoutException());
        when(users.getFriendIds(VIEWER)).thenAnswer(call -> fallback.getFriendIds(VIEWER));

        expectIds(0, 20, List.of("friend-review")).andExpect(jsonPath("$.data[0].feedReason").doesNotExist());
    }

    private ResultActions expectIds(int page, int size, List<String> ids) throws Exception {
        return mvc.perform(get("/api/feed/me").param("page", String.valueOf(page)).param("size", String.valueOf(size))
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", is(ids)));
    }

    private void inNetwork(PostDto post) {
        add(post);
        network.add(post.id());
    }

    private void add(PostDto post) {
        visible.put(post.id(), post);
    }

    private PostDto post(String id, String author, String privacy, Integer reviewScore) {
        return post(id, author, privacy, reviewScore, 1);
    }

    private PostDto post(String id, String author, String privacy, Integer reviewScore, int hoursOld) {
        var review = reviewScore == null ? null : new PostDto.ReviewDto(reviewScore, List.of());
        return new PostDto(id, author, "content", List.of(), privacy, List.of(), null, null, null, 0, 0, false, 0,
                now.minus(Duration.ofHours(hoursOld)), null, review == null ? "SHARE" : "REVIEW", null, "place", null,
                "PUBLISHED", null, null, null, null, null, null, review, null, null);
    }
}
