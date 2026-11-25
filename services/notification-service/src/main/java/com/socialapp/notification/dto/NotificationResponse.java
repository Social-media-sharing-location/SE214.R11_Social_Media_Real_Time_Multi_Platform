package com.socialapp.notification.dto;

import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;

import java.time.Instant;

/**
 * What the recipient may see of a stored notification right now. {@code restricted} means the
 * actor and the target were withheld because the recipient can no longer read the content (or
 * access could not be verified); the stored document itself is never changed.
 */
public record NotificationResponse(String id, String recipientId, String actorId, NotificationType type,
                                   String targetType, String targetId, String message, boolean read,
                                   Instant createdAt, boolean restricted) {

    public static final String RESTRICTED_MESSAGE = "Nội dung liên quan không còn khả dụng với bạn";

    public static NotificationResponse full(Notification n) {
        return new NotificationResponse(n.getId(), n.getRecipientId(), n.getActorId(), n.getType(),
                n.getTargetType(), n.getTargetId(), n.getMessage(), n.isRead(), n.getCreatedAt(), false);
    }

    public static NotificationResponse restricted(Notification n) {
        return new NotificationResponse(n.getId(), n.getRecipientId(), null, n.getType(),
                null, null, RESTRICTED_MESSAGE, n.isRead(), n.getCreatedAt(), true);
    }
}
