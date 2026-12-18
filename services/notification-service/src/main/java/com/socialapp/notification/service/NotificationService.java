package com.socialapp.notification.service;

import com.socialapp.common.event.PlaceModerationEvent;
import com.socialapp.common.event.PlaceRecommendationEvent;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.dto.NotificationResponse;
import com.socialapp.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class NotificationService {

    static final String QUEUE = "/queue/notifications";
    private static final int MAX_COMMENT_POST_CACHE = 10_000;

    private final NotificationRepository notificationRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final NotificationAccessPolicy accessPolicy;

    private final Map<String, String> commentToPostCache = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MAX_COMMENT_POST_CACHE;
                }
            });

    public Notification notifyPostDiscarded(PostDiscardedEvent event) {
        String message = event.reason() + (event.retryAt() == null ? "" : ". Có thể tạo REVIEW mới từ " + event.retryAt());
        String proposalId = event.proposalId() != null && !event.proposalId().isBlank()
                ? event.proposalId().trim()
                : null;
        // C-06: the discarded post does not exist at /post/{id} (404), so route to PROPOSAL /proposals instead.
        return createAndPushOnce("post-discarded:" + event.eventId(), event.recipientId(), event.actorId(),
                NotificationType.POST_DISCARDED, "PROPOSAL", proposalId, message, event.occurredAt());
    }

    /** Records commentId -> postId when a comment arrives so later COMMENT reactions can deep-link to the Post (C-06). */
    public void rememberCommentPost(String commentId, String postId) {
        if (commentId != null && !commentId.isBlank() && postId != null && !postId.isBlank()) {
            commentToPostCache.put(commentId.trim(), postId.trim());
        }
    }

    /** Resolves parent postId for a comment from cache or stored comment notification, if available (C-06). */
    public Optional<String> findPostIdForComment(String commentId) {
        if (commentId == null || commentId.isBlank()) {
            return Optional.empty();
        }
        String normalized = commentId.trim();
        String cached = commentToPostCache.get(normalized);
        if (cached != null && !cached.isBlank()) {
            return Optional.of(cached);
        }
        return notificationRepository.findById("comment:" + normalized)
                .filter(n -> "POST".equalsIgnoreCase(n.getTargetType())
                        && n.getTargetId() != null && !n.getTargetId().isBlank())
                .map(Notification::getTargetId);
    }

    /** Proposal approved/rejected, or a Post that waited on it published. Deduplicated by the outbox event id. */
    public Notification notifyPlaceModeration(PlaceModerationEvent event) {
        boolean decided = PlaceModerationEvent.PROPOSAL_DECIDED.equals(event.eventType());
        String message;
        if (!decided) {
            message = "Bài viết đang chờ của bạn đã được đăng sau khi địa điểm được duyệt";
        } else if ("APPROVED".equals(event.decision())) {
            message = "Đề xuất địa điểm của bạn đã được duyệt";
        } else {
            message = "Đề xuất địa điểm của bạn bị từ chối" + (event.reason() == null ? "" : ": " + event.reason());
        }
        return createAndPushOnce("place-moderation:" + event.eventId(), event.recipientId(), event.actorId(),
                decided ? NotificationType.PLACE_PROPOSAL : NotificationType.PENDING_POST,
                event.targetType(), event.targetId(), message, event.occurredAt());
    }

    public Notification notifyPlaceRecommendation(PlaceRecommendationEvent event) {
        String message = "Quán mới hợp gu bạn: " + event.placeName() + " · " + event.reason();
        // BR-09: this recommendation has a Place target and no review author as its actor.
        return createAndPushOnce("place-recommendation:" + event.eventId(), event.recipientId(), null,
                NotificationType.PLACE_RECOMMENDATION, "PLACE", event.placeId(), message, event.occurredAt());
    }

    /**
     * Stores the notification under an id derived from the business event, so redelivering the same
     * event (Kafka is at-least-once) never creates a second notification and keeps its read flag.
     * The push is repeated on redelivery: if the WebSocket push failed after the insert, the retry
     * still reaches the recipient, and the client only refreshes its list on a push.
     */
    public Notification createAndPushOnce(String id, String recipientId, String actorId, NotificationType type,
                                          String targetType, String targetId, String message, Instant occurredAt) {
        Notification saved;
        try {
            saved = notificationRepository.insert(Notification.builder().id(id)
                    .recipientId(recipientId).actorId(actorId).type(type)
                    .targetType(targetType).targetId(targetId).message(message).read(false)
                    .createdAt(occurredAt != null ? occurredAt : Instant.now()).build());
        } catch (DuplicateKeyException duplicate) {
            saved = notificationRepository.findById(id).orElseThrow(() -> duplicate);
        }
        push(saved);
        return saved;
    }

    /** Pushes only what the recipient may currently see; a notification hidden by a block is not pushed. */
    private void push(Notification notification) {
        accessPolicy.forRecipient(notification.getRecipientId()).view(notification)
                .ifPresent(view -> messagingTemplate.convertAndSendToUser(notification.getRecipientId(), QUEUE, view));
    }

    /**
     * Only the recipient's own notifications, each filtered by their access rights at read time.
     * Like other filtered lists in the system, totalElements stays the unfiltered count.
     */
    public Page<NotificationResponse> getMyNotifications(String userId, Pageable pageable) {
        Page<Notification> page = notificationRepository.findByRecipientIdOrderByCreatedAtDesc(userId, pageable);
        NotificationAccessPolicy.Viewer viewer = accessPolicy.forRecipient(userId);
        List<NotificationResponse> visible = page.getContent().stream()
                .map(viewer::view)
                .flatMap(java.util.Optional::stream)
                .toList();
        return new PageImpl<>(visible, page.getPageable(), page.getTotalElements());
    }

    public NotificationResponse markRead(String id, String userId) {
        Notification notification = ownNotification(id, userId);
        notification.setRead(true);
        Notification saved = notificationRepository.save(notification);
        return accessPolicy.forRecipient(userId).view(saved).orElseGet(() -> NotificationResponse.restricted(saved));
    }

    public void markAllRead(String userId) {
        List<Notification> unread = notificationRepository.findByRecipientIdAndReadFalse(userId);
        unread.forEach(n -> n.setRead(true));
        notificationRepository.saveAll(unread);
    }

    /**
     * Unread notifications the recipient would actually see: a block hides them from the list, so they
     * are not counted either. One count query, plus one relationship check per distinct unread actor.
     */
    public long unreadCount(String userId) {
        long unread = notificationRepository.countByRecipientIdAndReadFalse(userId);
        if (unread == 0) return 0;
        NotificationAccessPolicy.Viewer viewer = accessPolicy.forRecipient(userId);
        List<String> blockedActors = notificationRepository.findUnreadActorIds(userId).stream()
                .filter(viewer::isBlocked)
                .toList();
        if (blockedActors.isEmpty()) return unread;
        return unread - notificationRepository.countByRecipientIdAndReadFalseAndActorIdInAndTypeNotIn(
                userId, blockedActors, NotificationAccessPolicy.SYSTEM);
    }

    public void delete(String id, String userId) {
        notificationRepository.delete(ownNotification(id, userId));
    }

    /**
     * Another user's notification is reported exactly like a missing one, so its id cannot be used to
     * probe whether it exists.
     */
    private Notification ownNotification(String id, String userId) {
        return notificationRepository.findById(id)
                .filter(notification -> notification.getRecipientId() != null
                        && notification.getRecipientId().equals(userId))
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found"));
    }
}
