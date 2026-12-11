package com.socialapp.common.event;

import java.time.Instant;

/** One committed invitation, voting round or final result addressed to one member. */
public record OutingEvent(String eventId, String recipientId, String outingId, String kind,
                          Instant occurredAt, String actorId) {}
