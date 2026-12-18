package com.socialapp.feed.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.feed.client.RecommendationClient;
import com.socialapp.feed.dto.FeedRecommendations;
import com.socialapp.feed.dto.FeedRecommendations.Item;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

@Slf4j
@Component
public class FeedRecommendationCache implements AutoCloseable {
    private static final Duration FRESH_FOR = Duration.ofMinutes(10);
    // A returning user gets last week's list at once while it refreshes. Access, blocks and friendship are checked on
    // every read, so an old entry cannot show a post the viewer may no longer see.
    private static final Duration RETENTION = Duration.ofDays(7);
    private static final Duration FAILURE_TTL = Duration.ofMinutes(1);
    private static final Duration REFRESH_LEASE = Duration.ofMinutes(1);
    // post-service checks access post by post, so every extra id slows the feed down. At the default 30% ratio,
    // 30 recommendations already cover about 100 posts of scrolling.
    private static final int LIMIT = 30;
    private static final Pattern POST_ID = Pattern.compile("[a-zA-Z0-9_-]{1,255}");
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            end
            return 0
            """, Long.class);

    private record Entry(List<Item> items, long fetchedAt) {}

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final RecommendationClient client;
    private final long coldWaitMs;
    private final Clock clock;
    private final ConcurrentHashMap<String, CompletableFuture<List<Item>>> pending = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), new CustomizableThreadFactory("feed-recommendation-"));

    @Autowired
    public FeedRecommendationCache(StringRedisTemplate redis, ObjectMapper json, RecommendationClient client,
                                   @Value("${feed.recommendation.cold-wait-ms:300}") long coldWaitMs) {
        this(redis, json, client, coldWaitMs, Clock.systemUTC());
    }

    FeedRecommendationCache(StringRedisTemplate redis, ObjectMapper json, RecommendationClient client,
                            long coldWaitMs, Clock clock) {
        this.redis = redis;
        this.json = json;
        this.client = client;
        this.coldWaitMs = Math.max(0, coldWaitMs);
        this.clock = clock;
    }

    List<Item> get(String viewerId) {
        String key = "feed:recommendations:" + viewerId;
        Entry cached;
        try {
            var values = redis.opsForValue();
            cached = read(values.get(key));
            if (cached == null && values.get(key + ":failure") != null) {
                return List.of();
            }
        } catch (DataAccessException ignored) {
            return List.of();
        }
        if (isFresh(cached)) {
            return cached.items();
        }
        CompletableFuture<List<Item>> refreshed = schedule(key, viewerId);
        if (cached != null) {
            return cached.items();
        }
        try {
            return refreshed.get(coldWaitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ignored) {
            // The first page can proceed while the cache fills in the background.
        }
        return List.of();
    }

    private CompletableFuture<List<Item>> schedule(String key, String viewerId) {
        var result = new CompletableFuture<List<Item>>();
        var existing = pending.putIfAbsent(key, result);
        if (existing != null) {
            return existing;
        }
        try {
            executor.execute(() -> {
                List<Item> refreshed = List.of();
                try {
                    refreshed = refresh(key, viewerId);
                } catch (RuntimeException | JsonProcessingException failure) {
                    // NFR-06: exceptions from HTTP/Redis can contain request or response data.
                    log.warn("Feed recommendation refresh failed ({})", failure.getClass().getSimpleName());
                } finally {
                    pending.remove(key, result);
                    result.complete(refreshed);
                }
            });
        } catch (RejectedExecutionException ignored) {
            pending.remove(key, result);
            result.complete(List.of());
        }
        return result;
    }

    private List<Item> refresh(String key, String viewerId) throws JsonProcessingException {
        var values = redis.opsForValue();
        String failureKey = key + ":failure";
        if (values.get(failureKey) != null) {
            return List.of();
        }
        String lockKey = key + ":refresh";
        String token = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(values.setIfAbsent(lockKey, token, REFRESH_LEASE))) {
            return List.of();
        }
        try {
            // Another instance may have completed a refresh before we acquired the lease.
            Entry cached = read(values.get(key));
            if (isFresh(cached)) {
                return cached.items();
            }
            if (values.get(failureKey) != null) {
                return List.of();
            }
            FeedRecommendations reply = fetch(viewerId);
            if (reply == null) {
                values.set(failureKey, "1", FAILURE_TTL);
                return List.of();
            }
            values.set(key, json.writeValueAsString(new Entry(reply.items(), clock.millis())), RETENTION);
            return reply.items();
        } finally {
            redis.execute(RELEASE, List.of(lockKey), token);
        }
    }

    private Entry read(String cached) {
        if (cached == null) {
            return null;
        }
        try {
            Entry entry = json.readValue(cached, Entry.class);
            long now = clock.millis();
            if (entry != null && entry.fetchedAt() > 0 && entry.fetchedAt() <= now
                    && now - entry.fetchedAt() < RETENTION.toMillis() && valid(entry.items())) {
                return entry;
            }
        } catch (JsonProcessingException ignored) {
            // Invalid or legacy entries are cache misses.
        }
        return null;
    }

    private boolean isFresh(Entry entry) {
        return entry != null && clock.millis() - entry.fetchedAt() < FRESH_FOR.toMillis();
    }

    private FeedRecommendations fetch(String viewerId) {
        try {
            FeedRecommendations reply = client.getFeedPosts(viewerId, LIMIT);
            if (reply != null && valid(reply.items())) {
                return reply;
            }
            log.warn("Feed recommendation refresh returned no usable response");
        } catch (RuntimeException failure) {
            log.warn("Feed recommendation request failed ({})", failure.getClass().getSimpleName());
        }
        return null;
    }

    private boolean valid(List<Item> items) {
        if (items == null || items.size() > LIMIT) {
            return false;
        }
        var ids = new HashSet<String>();
        return items.stream().allMatch(item -> validItem(item) && ids.add(item.postId()));
    }

    @PreDestroy
    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(12, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    static boolean validItem(Item item) {
        return item != null && item.postId() != null && POST_ID.matcher(item.postId()).matches()
                && item.reason() != null && (item.authorScore() == 4 || item.authorScore() == 5);
    }
}
