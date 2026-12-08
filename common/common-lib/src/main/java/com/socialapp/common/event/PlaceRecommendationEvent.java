package com.socialapp.common.event;

import java.time.Instant;

/** SE214-85 recommendation backed by aggregate review evidence. BR-09: no author identity. */
public record PlaceRecommendationEvent(String eventId, String recipientId, String placeId,
                                       String placeName, String reason, Instant occurredAt) {
}
