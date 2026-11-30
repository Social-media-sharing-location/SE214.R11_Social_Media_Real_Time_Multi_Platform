package com.socialapp.notification.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.notification.client.CommentReadAccessClient;
import com.socialapp.notification.client.PostReadAccessClient;
import com.socialapp.notification.client.UserRelationshipClient;
import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.dto.NotificationResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Applies the recipient's access rights at the moment a notification is read or pushed
 * (FR-03, FR-09, UC-SOC-07), not at the moment it was created:
 * <ul>
 *   <li>A block between the recipient and the actor (either direction) hides the notification.</li>
 *   <li>A POST/COMMENT target the recipient can no longer read (FRIENDS or CUSTOM post of a non-friend,
 *       privacy narrowed later, Post removed) is shown restricted: no actor (which would reveal e.g. the
 *       author of a FRIENDS REVIEW), no target id or link, a neutral message.</li>
 *   <li>If a check cannot be completed the notification is restricted too (fail closed).</li>
 * </ul>
 * System notifications about the recipient's own proposal, pending Post or a Place they reviewed come from
 * an Admin decision and need no check.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationAccessPolicy {

    /** Notifications about the recipient's own content from an Admin decision; never filtered. */
    public static final Set<NotificationType> SYSTEM =
            EnumSet.of(NotificationType.POST_DISCARDED, NotificationType.PLACE_PROPOSAL, NotificationType.PENDING_POST,
                    NotificationType.FANPAGE_TAKEOVER);

    private final PostReadAccessClient posts;
    private final CommentReadAccessClient comments;
    private final UserRelationshipClient relationships;

    /** One recipient's checks, memoized so a page of notifications costs one lookup per actor/target. */
    public Viewer forRecipient(String recipientId) {
        return new Viewer(recipientId);
    }

    public final class Viewer {
        private final String recipientId;
        private final Map<String, Optional<Boolean>> blocked = new HashMap<>();
        private final Map<String, Optional<Boolean>> readable = new HashMap<>();

        private Viewer(String recipientId) {
            this.recipientId = recipientId;
        }

        /** Empty when the notification must not be shown at all. */
        public Optional<NotificationResponse> view(Notification notification) {
            if (SYSTEM.contains(notification.getType())) {
                return Optional.of(NotificationResponse.full(notification));
            }
            String actor = notification.getActorId();
            if (actor != null && !actor.equals(recipientId)) {
                Optional<Boolean> block = blocked(actor);
                if (block.isEmpty()) return Optional.of(NotificationResponse.restricted(notification));
                if (block.get()) return Optional.empty();
            }
            String type = notification.getTargetType();
            String target = notification.getTargetId();
            if (target != null && ("POST".equals(type) || "COMMENT".equals(type))
                    && !readable(type, target).orElse(false)) {
                return Optional.of(NotificationResponse.restricted(notification));
            }
            return Optional.of(NotificationResponse.full(notification));
        }

        /** True only for a confirmed block in either direction (an unverifiable actor is not counted as blocked). */
        public boolean isBlocked(String actor) {
            return actor != null && !actor.equals(recipientId) && blocked(actor).orElse(false);
        }

        private Optional<Boolean> blocked(String actor) {
            return blocked.computeIfAbsent(actor, key -> {
                try {
                    UserRelationshipClient.Relationship relationship = relationships.get(key, recipientId);
                    return relationship == null ? Optional.empty() : Optional.of(relationship.blocked());
                } catch (RuntimeException failure) {
                    log.warn("Relationship check failed for a notification actor: {}", failure.toString());
                    return Optional.empty();
                }
            });
        }

        private Optional<Boolean> readable(String targetType, String targetId) {
            return readable.computeIfAbsent(targetType + ":" + targetId, key -> {
                try {
                    ContentAccessResponse access = "POST".equals(targetType)
                            ? posts.check(targetId, recipientId)
                            : comments.check(targetId, recipientId);
                    return Optional.of(access != null && access.exists() && access.accessible());
                } catch (RuntimeException failure) {
                    log.warn("Access check failed for a notification target: {}", failure.toString());
                    return Optional.empty();
                }
            });
        }
    }
}
