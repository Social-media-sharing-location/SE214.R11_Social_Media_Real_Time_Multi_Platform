package com.socialapp.common.event;

import java.time.Instant;

/** Internal event; content/media are resolved only through authorized APIs. */
public record PostDiscardedEvent(String eventId, String postId, String proposalId,
                                 String recipientId, String actorId, String reasonCode,
                                 String reason, Instant retryAt, long version, Instant occurredAt) {}
