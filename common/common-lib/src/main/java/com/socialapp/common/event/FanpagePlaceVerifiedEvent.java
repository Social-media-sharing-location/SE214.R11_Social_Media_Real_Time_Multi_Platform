package com.socialapp.common.event;

import java.time.Instant;

/**
 * An Admin approved a Fanpage's verification for a Place: the Fanpage now officially represents it.
 * Published only after the approval committed; a pending, rejected or conflicting request never
 * produces this event. {@code verificationId} identifies the takeover for deduplication.
 */
public record FanpagePlaceVerifiedEvent(String verificationId, String fanpageId, String placeId,
                                        String reviewedBy, Instant verifiedAt) {
}
