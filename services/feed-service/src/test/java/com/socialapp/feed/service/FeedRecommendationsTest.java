package com.socialapp.feed.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.RecommendationClient;
import com.socialapp.feed.client.RecommendationClientFallbackFactory;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.dto.FeedRecommendations;
import com.socialapp.feed.dto.FeedRecommendations.Item;
import com.socialapp.feed.dto.PostDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static com.socialapp.feed.dto.FeedRecommendations.Reason.FRIEND_RATED;
import static com.socialapp.feed.dto.FeedRecommendations.Reason.TASTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FeedRecommendationsTest {
    private static final String USER = "viewer";
    private static final String CACHE = "feed:recommendations:" + USER;
    private static final String FAILURE = CACHE + ":failure";

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private ZSetOperations<String, String> pool;
    @Mock private SetOperations<String, String> seen;
    @Mock private RecommendationClient recommendations;
    @Mock private PostClient posts;
    @Mock private UserClient users;

    private final Map<String, String> stored = new ConcurrentHashMap<>();
    private final Map<String, PostDto> visible = new LinkedHashMap<>();
    private FeedQueryService feed;
    private FeedRecommendationCache cache;
    private Instant now;

    @BeforeEach
    void setUp() {
        ObjectMapper json = new ObjectMapper();
        cache = new FeedRecommendationCache(redis, json, recommendations, 900);
        feed = new FeedQueryService(redis, posts, cache, new FeedPageOrder(redis, json), 0.30, 1.5, users);
        now = Instant.now();
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> stored.get(call.getArgument(0)));
        lenient().doAnswer(call -> stored.put(call.getArgument(0), call.getArgument(1)))
                .when(values).set(anyString(), anyString(), any(Duration.class));
        lenient().when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> stored.putIfAbsent(call.getArgument(0), call.getArgument(1)) == null);
        lenient().when(redis.execute(any(), eq(List.of(CACHE + ":refresh")), anyString()))
                .thenAnswer(call -> stored.remove(CACHE + ":refresh", call.getArgument(2)) ? 1L : 0L);
        when(redis.opsForZSet()).thenReturn(pool);
        when(redis.opsForSet()).thenReturn(seen);
        when(posts.getBatch(anyString(), eq(USER))).thenAnswer(call ->
                ApiResponse.success(Arrays.stream(call.<String>getArgument(0).split(","))
                        .map(visible::get).filter(Objects::nonNull).toList()));
    }

    @AfterEach
    void tearDown() {
        cache.close();
    }

    @Test
    void friendReviewRanksAboveAnEqualPostAndKeepsItsScore() {
        when(pool.reverseRange("feed:" + USER, 0, 199)).thenReturn(Set.of("regular", "friend"));
        addPost("regular", "followed", now);
        addPost("friend", "friend-author", now);
        when(users.getFriendIds(USER)).thenReturn(List.of("friend-author"));
        when(recommendations.getFeedPosts(USER, 100))
                .thenReturn(new FeedRecommendations(List.of(new Item("friend", FRIEND_RATED, 5))));

        var result = feed.getFeed(USER, 0, 10);

        assertThat(result).extracting(PostDto::id).containsExactly("friend", "regular");
        assertThat(result.get(0).recommendationReason()).isEqualTo(FRIEND_RATED);
        assertThat(result.get(0).authorScore()).isEqualTo(5);
        verify(values).set(eq(CACHE), anyString(), eq(Duration.ofHours(24)));
    }

    @Test
    void cachedIdsAreRecheckedAndSeenUpdatesKeepPagesDisjoint() {
        when(pool.reverseRange("feed:" + USER, 0, 199)).thenReturn(Set.of("ordinary", "another"));
        addPost("ordinary", "followed", now);
        addPost("another", "followed", now.minusSeconds(3600));
        addPost("blocked-later", "stranger", now.minus(Duration.ofDays(8)));
        addPost("old-but-eligible", "stranger", now.minus(Duration.ofDays(9)));
        addPost("own", USER, now);
        when(recommendations.getFeedPosts(USER, 100)).thenReturn(new FeedRecommendations(List.of(
                new Item("blocked-later", TASTE, 5), new Item("old-but-eligible", TASTE, 4),
                new Item("own", TASTE, 5), new Item("ordinary", TASTE, 5))));

        var first = feed.getFeed(USER, 0, 1);
        feed.markSeen(USER, List.of("ordinary"));
        lenient().when(seen.members("feed:seen:" + USER)).thenReturn(Set.of("ordinary"));
        visible.remove("blocked-later");
        var all = Stream.of(first, feed.getFeed(USER, 1, 1), feed.getFeed(USER, 2, 1), feed.getFeed(USER, 3, 1))
                .flatMap(List::stream).toList();

        assertThat(all).extracting(PostDto::id).containsExactly("ordinary", "another", "old-but-eligible");
        assertThat(all.get(0).recommendationReason()).isNull();
        assertThat(all.get(2).recommendationReason()).isEqualTo(TASTE);
        verify(recommendations).getFeedPosts(USER, 100);
    }

    @Test
    void emptyFollowedPoolStillShowsRecommendationsInRecencyOrder() {
        addPost("fresh", "stranger", now);
        addPost("old", "stranger", now.minus(Duration.ofDays(8)));
        when(recommendations.getFeedPosts(USER, 100)).thenReturn(new FeedRecommendations(List.of(
                new Item("old", TASTE, 4), new Item("fresh", TASTE, 5))));

        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("fresh", "old");
    }

    @Test
    void malformedReplyAndRecommendationTimeoutUseOrdinaryFeedAndNegativeCache() {
        when(pool.reverseRange("feed:" + USER, 0, 199)).thenReturn(Set.of("ordinary"));
        addPost("ordinary", "followed", now);
        when(recommendations.getFeedPosts(USER, 100))
                .thenThrow(new IllegalStateException("malformed reply"))
                .thenAnswer(call -> new RecommendationClientFallbackFactory()
                        .create(new TimeoutException()).getFeedPosts(USER, 100));

        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("ordinary");
        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("ordinary");
        stored.remove(FAILURE);
        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("ordinary");
        verify(values, times(2)).set(eq(FAILURE), anyString(), eq(Duration.ofMinutes(1)));
        assertThat(stored).doesNotContainKey(CACHE);
    }

    @Test
    void corruptCacheAndRedisReadFailureUseOrdinaryFeed() {
        when(pool.reverseRange("feed:" + USER, 0, 199)).thenReturn(Set.of("ordinary"));
        addPost("ordinary", "followed", now);
        when(recommendations.getFeedPosts(USER, 100)).thenReturn(new FeedRecommendations(List.of()));
        stored.put(CACHE, "garbage");
        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("ordinary");
        stored.put(CACHE, "{\"items\":[]}");
        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("ordinary");
        stored.put(CACHE, """
                {"items":[{"postId":"bad","reason":0,"authorScore":4.8}],"fetchedAt":%d}
                """.formatted(now.toEpochMilli()));
        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("ordinary");
        when(values.get(CACHE)).thenThrow(new RedisConnectionFailureException("unavailable"));
        assertThat(feed.getFeed(USER, 0, 10)).extracting(PostDto::id).containsExactly("ordinary");
        verify(recommendations, times(3)).getFeedPosts(USER, 100);
    }

    @Test
    void refreshingWithAnUnavailableRecommenderDropsThePreviousPageOrder() {
        when(pool.reverseRange("feed:" + USER, 0, 199)).thenReturn(Set.of("ordinary", "another"));
        addPost("ordinary", "followed", now);
        addPost("another", "followed", now.minusSeconds(3600));
        addPost("recommended", "stranger", now);
        when(recommendations.getFeedPosts(USER, 100))
                .thenReturn(new FeedRecommendations(List.of(new Item("recommended", TASTE, 5))))
                .thenReturn(null);

        assertThat(feed.getFeed(USER, 0, 1)).extracting(PostDto::id).containsExactly("ordinary");
        stored.remove(CACHE);
        assertThat(feed.getFeed(USER, 0, 1)).extracting(PostDto::id).containsExactly("ordinary");
        assertThat(feed.getFeed(USER, 1, 1)).extracting(PostDto::id).containsExactly("another");
        assertThat(feed.getFeed(USER, 2, 1)).isEmpty();
    }

    private void addPost(String id, String author, Instant createdAt) {
        visible.put(id, new PostDto(id, author, "content", List.of(), "PUBLIC", List.of(), null, null,
                null, 0, 0, false, 0, createdAt));
    }
}
