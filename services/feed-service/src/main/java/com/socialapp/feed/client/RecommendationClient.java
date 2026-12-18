package com.socialapp.feed.client;

import com.socialapp.feed.dto.FeedRecommendations;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "recommendation-service", fallbackFactory = RecommendationClientFallbackFactory.class)
public interface RecommendationClient {
    @GetMapping("/internal/recommendations/feed-posts")
    FeedRecommendations getFeedPosts(@RequestHeader("X-User-Id") String viewerId, @RequestParam("limit") int limit);
}
