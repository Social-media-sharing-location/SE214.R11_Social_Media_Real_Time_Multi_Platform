package com.socialapp.feed.client;

import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

@Component
public class RecommendationClientFallbackFactory implements FallbackFactory<RecommendationClient> {
    @Override
    public RecommendationClient create(Throwable cause) {
        // A failed read gets a shorter cache lifetime than a successful empty reply.
        return (viewerId, limit) -> null;
    }
}
