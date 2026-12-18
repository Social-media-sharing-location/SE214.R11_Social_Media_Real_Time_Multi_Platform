package com.socialapp.feed.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.feed.dto.FeedRecommendations.Item;
import com.socialapp.feed.dto.PostDto;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

@Component
public class FeedPageOrder {
    private static final Duration TTL = Duration.ofMinutes(10);

    record Order(String id, List<String> ids, Map<String, Item> recommendations) {}

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public FeedPageOrder(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    Order get(String viewerId, int size) throws JsonProcessingException {
        String raw = redis.opsForValue().get(key(viewerId, size));
        if (raw == null) {
            return null;
        }
        Order order = json.readValue(raw, Order.class);
        if (order == null || order.id() == null || order.ids() == null || order.recommendations() == null
                || order.ids().contains(null) || new HashSet<>(order.ids()).size() != order.ids().size()
                || !order.ids().containsAll(order.recommendations().keySet())
                || order.recommendations().values().stream().anyMatch(item -> !FeedRecommendationCache.validItem(item))) {
            throw new IllegalArgumentException("Invalid feed order");
        }
        return order;
    }

    Order begin(String viewerId, int size, List<PostDto> ranked, Map<String, Item> recommendations)
            throws JsonProcessingException {
        var order = new Order(UUID.randomUUID().toString(), ranked.stream().map(PostDto::id).toList(),
                recommendations);
        redis.opsForValue().set(key(viewerId, size), json.writeValueAsString(order), TTL);
        return order;
    }

    void clear(String viewerId, int size) {
        try {
            redis.delete(key(viewerId, size));
        } catch (DataAccessException ignored) {
            // A failed order-cache write must leave the ordinary feed available.
        }
    }

    List<PostDto> page(Order order, int page, int size, Function<List<String>, Map<String, PostDto>> hydrate) {
        var values = redis.opsForValue();
        String offsetKey = "feed:order-offset:" + order.id() + ":";
        int count = order.ids().size();
        String previous = page == 0 ? null : values.get(offsetKey + (page - 1));
        int start = previous == null ? (int) Math.min((long) page * size, count) : offset(previous, count);
        String recordedEnd = values.get(offsetKey + page);
        int bound = recordedEnd == null ? count : offset(recordedEnd, count);
        var result = new ArrayList<PostDto>();
        int end = start;
        // Advance past rows denied during hydration so a new block leaves the next page able to fill.
        while (end < bound && result.size() < size) {
            int batchEnd = (int) Math.min((long) end + Math.max(20, size - result.size()), bound);
            Map<String, PostDto> hydrated = hydrate.apply(order.ids().subList(end, batchEnd));
            while (end < batchEnd && result.size() < size) {
                PostDto post = hydrated.get(order.ids().get(end++));
                if (post != null) {
                    result.add(post);
                }
            }
        }
        if (recordedEnd == null && !result.isEmpty()
                && Boolean.FALSE.equals(values.setIfAbsent(offsetKey + page, Integer.toString(end),
                        TTL))) {
            String winner = values.get(offsetKey + page);
            if (winner != null && offset(winner, count) < end) {
                var claimed = new HashSet<>(order.ids().subList(start, Math.max(start, offset(winner, count))));
                return result.stream().filter(post -> claimed.contains(post.id())).toList();
            }
        }
        return result;
    }

    private int offset(String value, int count) {
        return Math.max(0, Math.min(Integer.parseInt(value), count));
    }

    private String key(String viewerId, int size) {
        return "feed:order:" + viewerId + ":" + size;
    }
}
