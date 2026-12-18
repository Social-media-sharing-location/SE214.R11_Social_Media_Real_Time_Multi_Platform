package com.socialapp.feed.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.RecommendationClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.controller.FeedController;
import com.socialapp.feed.dto.FeedRecommendations;
import com.socialapp.feed.dto.FeedRecommendations.Item;
import com.socialapp.feed.dto.PostDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static com.socialapp.feed.dto.FeedRecommendations.Reason.TASTE;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class FeedRecommendationCacheTest {
    private static final String VIEWER = "viewer";
    private static final String KEY = "feed:recommendations:" + VIEWER;
    private static final String REFRESH = KEY + ":refresh";
    private static final String FAILURE = KEY + ":failure";
    private static final Item OLD = new Item("old", TASTE, 4);
    private static final Item NEW = new Item("new", TASTE, 5);

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private ZSetOperations<String, String> pool;
    @Mock private SetOperations<String, String> seen;
    @Mock private RecommendationClient recommendations;
    @Mock private PostClient posts;

    private final ObjectMapper json = new ObjectMapper();
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());
    private final Map<String, Stored> stored = new ConcurrentHashMap<>();
    private final ExecutorService requests = Executors.newFixedThreadPool(2);
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch written = new CountDownLatch(1);
    private final CountDownLatch lockDenied = new CountDownLatch(1);
    private FeedRecommendationCache cache;

    @BeforeEach
    void setUp() {
        cache = newCache();
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> {
            var value = stored.computeIfPresent(call.getArgument(0), (key, entry) -> live(entry) ? entry : null);
            return value == null ? null : value.value();
        });
        lenient().when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(call -> {
            String key = call.getArgument(0);
            var entry = new Stored(call.getArgument(1), now.get().plus(call.<Duration>getArgument(2)));
            boolean acquired = stored.compute(key, (ignored, current) -> live(current) ? current : entry) == entry;
            if (!acquired && REFRESH.equals(key)) {
                lockDenied.countDown();
            }
            return acquired;
        });
        lenient().doAnswer(call -> {
            String key = call.getArgument(0);
            stored.put(key, new Stored(call.getArgument(1), now.get().plus(call.<Duration>getArgument(2))));
            if (KEY.equals(key)) {
                written.countDown();
            }
            return null;
        }).when(values).set(anyString(), anyString(), any(Duration.class));
        lenient().when(redis.execute(any(), eq(List.of(REFRESH)), anyString())).thenAnswer(call -> {
            var lock = stored.get(REFRESH);
            return lock != null && lock.value().equals(call.getArgument(2)) && stored.remove(REFRESH, lock)
                    ? 1L : 0L;
        });
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        requests.shutdownNow();
        cache.close();
    }

    @Test
    void slowColdRefreshServesOrdinaryPageThenFillsRecommendations() throws Exception {
        when(redis.opsForZSet()).thenReturn(pool);
        when(pool.reverseRange("feed:" + VIEWER, 0, 199)).thenReturn(Set.of("ordinary"));
        when(redis.opsForSet()).thenReturn(seen);
        Map<String, PostDto> visible = Map.of("ordinary", post("ordinary"), "new", post("new"));
        when(posts.getBatch(anyString(), eq(VIEWER))).thenAnswer(call ->
                ApiResponse.success(Arrays.stream(call.<String>getArgument(0).split(",")).map(visible::get).toList()));
        var feed = new FeedQueryService(redis, posts, cache, new FeedPageOrder(redis, json), 0.30, 1.5,
                mock(UserClient.class));
        var mvc = MockMvcBuilders.standaloneSetup(new FeedController(feed)).addFilters(new HeaderAuthFilter()).build();
        blockRecommendationReply();

        var first = requests.submit(() -> mvc.perform(get("/api/feed/me").header("X-User-Id", VIEWER)
                .param("page", "0").param("size", "7")));
        assertThat(started.await(900, MILLISECONDS)).isTrue();
        first.get(900, MILLISECONDS).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value("ordinary"));
        assertThat(written.getCount()).isEqualTo(1);

        release.countDown();
        assertThat(written.await(900, MILLISECONDS)).isTrue();
        mvc.perform(get("/api/feed/me").header("X-User-Id", VIEWER).param("page", "0").param("size", "7"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[1].id").value("new"))
                .andExpect(jsonPath("$.data[1].recommendationReason").value("TASTE"));
        verify(recommendations).getFeedPosts(VIEWER, 100);
    }

    @Test
    void concurrentStaleReadersGetOldItemsWhileOneRefreshRuns() throws Exception {
        putStaleItems();
        blockRecommendationReply();

        var first = requests.submit(() -> cache.get(VIEWER));
        assertThat(started.await(900, MILLISECONDS)).isTrue();
        try (var otherInstance = newCache()) {
            var second = requests.submit(() -> otherInstance.get(VIEWER));
            assertThat(first.get(900, MILLISECONDS)).containsExactly(OLD);
            assertThat(second.get(900, MILLISECONDS)).containsExactly(OLD);
            assertThat(lockDenied.await(900, MILLISECONDS)).isTrue();
            assertThat(written.getCount()).isEqualTo(1);
        }

        release.countDown();
        assertThat(written.await(900, MILLISECONDS)).isTrue();
        assertThat(cache.get(VIEWER)).containsExactly(NEW);
        verify(recommendations).getFeedPosts(VIEWER, 100);
        verify(values).set(eq(KEY), anyString(), eq(Duration.ofHours(24)));
    }

    @Test
    void failedRefreshKeepsStaleItemsAndSuppressesRetriesForOneMinute() throws Exception {
        putStaleItems();
        when(recommendations.getFeedPosts(VIEWER, 100))
                .thenThrow(new IllegalStateException("unavailable"))
                .thenReturn(new FeedRecommendations(List.of(NEW)));

        assertThat(cache.get(VIEWER)).containsExactly(OLD);
        cache.close();
        assertThat(stored).doesNotContainKey(REFRESH);
        assertThat(stored.get(FAILURE).expiresAt()).isEqualTo(now.get().plusSeconds(60));
        now.updateAndGet(time -> time.plusSeconds(59));
        try (var otherInstance = newCache()) {
            assertThat(otherInstance.get(VIEWER)).containsExactly(OLD);
        }
        verify(recommendations).getFeedPosts(VIEWER, 100);
        assertThat(written.getCount()).isEqualTo(1);

        now.updateAndGet(time -> time.plusSeconds(1));
        try (var otherInstance = newCache()) {
            assertThat(otherInstance.get(VIEWER)).containsExactly(OLD);
            assertThat(written.await(900, MILLISECONDS)).isTrue();
            assertThat(otherInstance.get(VIEWER)).containsExactly(NEW);
        }
        verify(recommendations, times(2)).getFeedPosts(VIEWER, 100);
    }

    private FeedRecommendationCache newCache() {
        return new FeedRecommendationCache(redis, json, recommendations, 300, Clock.fixed(now.get(), ZoneOffset.UTC));
    }

    private boolean live(Stored entry) {
        return entry != null && entry.expiresAt().isAfter(now.get());
    }

    private void putStaleItems() throws Exception {
        var entry = Map.of("items", List.of(OLD), "fetchedAt", now.get().minusSeconds(600).toEpochMilli());
        stored.put(KEY, new Stored(json.writeValueAsString(entry), now.get().plus(Duration.ofHours(23))));
    }

    private void blockRecommendationReply() {
        when(recommendations.getFeedPosts(VIEWER, 100)).thenAnswer(call -> {
            started.countDown();
            assertThat(release.await(4, SECONDS)).isTrue();
            return new FeedRecommendations(List.of(NEW));
        });
    }

    private PostDto post(String id) {
        return new PostDto(id, "author", "content", List.of(), "PUBLIC", List.of(), null, null,
                null, 0, 0, false, 0, now.get());
    }

    private record Stored(String value, Instant expiresAt) {}
}
