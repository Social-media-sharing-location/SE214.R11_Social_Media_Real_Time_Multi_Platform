package com.socialapp.notification.service;

import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final SimpMessagingTemplate messagingTemplate;

    public Notification notifyPostDiscarded(PostDiscardedEvent event) {
        String message = event.reason() + (event.retryAt() == null ? "" : ". Có thể tạo REVIEW mới từ " + event.retryAt());
        String id = "post-discarded:" + event.eventId();
        Notification saved;
        try {
            saved = notificationRepository.insert(Notification.builder().id(id)
                    .recipientId(event.recipientId()).actorId(event.actorId()).type(NotificationType.POST_DISCARDED)
                    .targetType("POST").targetId(event.postId()).message(message)
                    .createdAt(event.occurredAt()).build());
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            // Keep the existing read flag on redelivery. If websocket delivery failed
            // after persistence, a retry may push the same notification ID again.
            saved = notificationRepository.findById(id).orElseThrow(() -> duplicate);
        }
        messagingTemplate.convertAndSendToUser(event.recipientId(), "/queue/notifications", saved);
        return saved;
    }

    public Notification createAndPush(String recipientId, String actorId, NotificationType type,
                                       String targetType, String targetId, String message) {
        Notification notification = Notification.builder()
                .recipientId(recipientId)
                .actorId(actorId)
                .type(type)
                .targetType(targetType)
                .targetId(targetId)
                .message(message)
                .read(false)
                .createdAt(Instant.now())
                .build();
        Notification saved = notificationRepository.save(notification);
        messagingTemplate.convertAndSendToUser(recipientId, "/queue/notifications", saved);
        return saved;
    }

    public Page<Notification> getMyNotifications(String userId, Pageable pageable) {
        return notificationRepository.findByRecipientIdOrderByCreatedAtDesc(userId, pageable);
    }

    public Notification markRead(String id, String userId) {
        Notification notification = notificationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found: " + id));
        if (!notification.getRecipientId().equals(userId)) {
            throw new ForbiddenException("Cannot modify another user's notification");
        }
        notification.setRead(true);
        return notificationRepository.save(notification);
    }

    public void markAllRead(String userId) {
        List<Notification> unread = notificationRepository.findByRecipientIdAndReadFalse(userId);
        unread.forEach(n -> n.setRead(true));
        notificationRepository.saveAll(unread);
    }

    public long unreadCount(String userId) {
        return notificationRepository.countByRecipientIdAndReadFalse(userId);
    }

    public void delete(String id, String userId) {
        Notification notification = notificationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found: " + id));
        if (!notification.getRecipientId().equals(userId)) {
            throw new ForbiddenException("Cannot modify another user's notification");
        }
        notificationRepository.delete(notification);
    }
}
