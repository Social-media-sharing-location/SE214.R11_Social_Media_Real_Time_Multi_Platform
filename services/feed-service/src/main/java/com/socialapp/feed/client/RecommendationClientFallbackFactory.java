package com.socialapp.feed.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class RecommendationClientFallbackFactory implements FallbackFactory<RecommendationClient> {
    @Override
    public RecommendationClient create(Throwable cause) {
        // NFR-06: Feign exception messages can include URLs, headers or reply bodies.
        log.warn("recommendation-service unavailable ({})", cause.getClass().getSimpleName());
        return (viewerId, limit) -> null;
    }
}
