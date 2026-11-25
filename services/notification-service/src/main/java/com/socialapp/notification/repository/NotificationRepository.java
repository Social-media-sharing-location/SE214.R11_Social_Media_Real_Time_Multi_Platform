package com.socialapp.notification.repository;

import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Collection;
import java.util.List;

public interface NotificationRepository extends MongoRepository<Notification, String> {

    Page<Notification> findByRecipientIdOrderByCreatedAtDesc(String recipientId, Pageable pageable);

    List<Notification> findByRecipientIdAndReadFalse(String recipientId);

    long countByRecipientIdAndReadFalse(String recipientId);

    /** Distinct actors of the recipient's unread notifications, so a block check costs one call per actor. */
    @Aggregation(pipeline = {
            "{ '$match': { 'recipientId': ?0, 'read': false, 'actorId': { '$ne': null } } }",
            "{ '$group': { '_id': '$actorId' } }"
    })
    List<String> findUnreadActorIds(String recipientId);

    long countByRecipientIdAndReadFalseAndActorIdInAndTypeNotIn(String recipientId, Collection<String> actorIds,
                                                                Collection<NotificationType> excludedTypes);
}
