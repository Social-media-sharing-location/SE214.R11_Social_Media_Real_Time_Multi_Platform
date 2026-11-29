package com.socialapp.common.event;

import java.time.Instant;
import java.util.List;

/**
 * Emitted by chat-service after a chat request is stored or decided (SE214-44).
 * {@code eventId} is deterministic per request and status ({@code <requestId>:<status>})
 * so consumers can deduplicate redeliveries. {@code fanpageId} is set when the request
 * was sent on behalf of an Official Fanpage; for Fanpage {@code ACCEPTED} events,
 * {@code notifyUserIds} carries the current Fanpage managers to notify so former managers
 * never receive acceptance notifications or conversation IDs.
 */
public record ChatRequestEvent(
        String eventId,
        String requestId,
        String senderId,
        String fanpageId,
        String recipientId,
        String status,
        String conversationId,
        List<String> notifyUserIds,
        Instant occurredAt
) {
    public ChatRequestEvent(
            String eventId,
            String requestId,
            String senderId,
            String fanpageId,
            String recipientId,
            String status,
            String conversationId,
            Instant occurredAt) {
        this(eventId, requestId, senderId, fanpageId, recipientId, status, conversationId, null, occurredAt);
    }
}
