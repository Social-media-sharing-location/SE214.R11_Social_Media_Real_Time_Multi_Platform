package com.socialapp.common.event;

import java.time.Instant;

/**
 * Outcome of an Admin decision on a Place proposal, written to the post outbox in the same
 * transaction as the decision so it is only published when that decision really committed.
 * <ul>
 *   <li>{@code PROPOSAL_DECIDED}: the proposer learns the proposal was approved or rejected
 *       ({@code targetType} PLACE when approved, PROPOSAL when rejected).</li>
 *   <li>{@code PENDING_POST_PUBLISHED}: a Post waiting on the proposal was published
 *       ({@code targetType} POST).</li>
 * </ul>
 * A discarded pending Post keeps using {@link PostDiscardedEvent}. {@code eventId} is the outbox
 * row id, so consumers can deduplicate at-least-once redelivery.
 */
public record PlaceModerationEvent(String eventId, String eventType, String recipientId, String actorId,
                                   String targetType, String targetId, String decision, String reason,
                                   Instant occurredAt) {
    public static final String PROPOSAL_DECIDED = "PROPOSAL_DECIDED";
    public static final String PENDING_POST_PUBLISHED = "PENDING_POST_PUBLISHED";
}
