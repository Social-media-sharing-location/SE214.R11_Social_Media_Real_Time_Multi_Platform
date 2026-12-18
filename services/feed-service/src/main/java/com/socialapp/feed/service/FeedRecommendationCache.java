package com.socialapp.feed.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.feed.client.RecommendationClient;
import com.socialapp.feed.dto.FeedRecommendations;
import com.socialapp.feed.dto.FeedRecommendations.Item;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

@Component
public class FeedRecommendationCache {
    static final Duration TTL = Duration.ofMinutes(10);
    private static final Duration FAILURE_TTL = Duration.ofMinutes(1);
    private static final int LIMIT = 100;
    private static final FeedRecommendations EMPTY = new FeedRecommendations(List.of());
    private static final Pattern POST_ID = Pattern.compile("[a-zA-Z0-9_-]{1,255}");

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final RecommendationClient client;

    public FeedRecommendationCache(StringRedisTemplate redis, ObjectMapper json, RecommendationClient client) {
        this.redis = redis;
        this.json = json;
        this.client = client;
    }

    List<Item> get(String viewerId) {
        String key = "feed:recommendations:" + viewerId;
        try {
            var values = redis.opsForValue();
            String cached = values.get(key);
            if (cached != null) {
                return read(cached);
            }
            FeedRecommendations reply = fetch(viewerId);
            FeedRecommendations entry = reply == null ? EMPTY : reply;
            if (Boolean.TRUE.equals(values.setIfAbsent(key, json.writeValueAsString(entry),
                    reply == null ? FAILURE_TTL : TTL))) {
                return entry.items();
            }
            // Use the winner of concurrent fills so readers share the same candidate set.
            return read(values.get(key));
        } catch (DataAccessException | JsonProcessingException ignored) {
            return List.of();
        }
    }

    private List<Item> read(String cached) throws JsonProcessingException {
        if (cached == null) {
            return List.of();
        }
        FeedRecommendations reply = json.readValue(cached, FeedRecommendations.class);
        return valid(reply) ? reply.items() : List.of();
    }

    private FeedRecommendations fetch(String viewerId) {
        try {
            FeedRecommendations reply = client.getFeedPosts(viewerId, LIMIT);
            return valid(reply) ? reply : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private boolean valid(FeedRecommendations reply) {
        if (reply == null || reply.items() == null || reply.items().size() > LIMIT) {
            return false;
        }
        var ids = new HashSet<String>();
        return reply.items().stream().allMatch(item -> validItem(item) && ids.add(item.postId()));
    }

    static boolean validItem(Item item) {
        return item != null && item.postId() != null && POST_ID.matcher(item.postId()).matches()
                && item.reason() != null && (item.authorScore() == 4 || item.authorScore() == 5);
    }
}
