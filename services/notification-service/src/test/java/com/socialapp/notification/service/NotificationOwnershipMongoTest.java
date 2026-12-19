package com.socialapp.notification.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.socialapp.common.event.CommentCreatedEvent;
import com.socialapp.common.event.FollowEvent;
import com.socialapp.common.event.PostTaggedEvent;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.notification.dto.NotificationResponse;
import com.socialapp.notification.event.NotificationEventListener;
import com.socialapp.notification.repository.NotificationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Recipient isolation and event deduplication against a real MongoDB (fresh database per test). */
@EnabledIfEnvironmentVariable(named = "NOTIFICATION_TEST_MONGO_URI", matches = "mongodb://.*")
class NotificationOwnershipMongoTest {
    private MongoClient client;
    private MongoTemplate mongo;
    private NotificationRepository repository;
    private NotificationService service;
    private NotificationEventListener listener;
    private final Instant now = Instant.parse("2026-11-28T00:00:00Z");

    @BeforeEach
    void setup() {
        client = MongoClients.create(System.getenv("NOTIFICATION_TEST_MONGO_URI"));
        mongo = new MongoTemplate(client, "se214_75_test_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new MongoRepositoryFactory(mongo).getRepository(NotificationRepository.class);
        service = new NotificationService(repository, mock(SimpMessagingTemplate.class), TestAccess.allowAll());
        listener = new NotificationEventListener(service);
    }

    @AfterEach
    void cleanup() {
        if (mongo != null) mongo.getDb().drop();
        if (client != null) client.close();
    }

    @Test
    void storedOutingNotificationsStayReadableAfterTheFeatureWasRemoved() {
        mongo.getCollection("notifications").insertOne(new org.bson.Document("_id", "outing:bob:1")
                .append("recipientId", "bob").append("actorId", "alice").append("type", "OUTING")
                .append("targetType", "OUTING").append("targetId", "outing-1").append("message", "Lời mời cũ")
                .append("read", false).append("createdAt", java.util.Date.from(now)));

        var rows = service.getMyNotifications("bob", PageRequest.of(0, 20)).getContent();

        assertThat(rows).extracting(NotificationResponse::id).containsExactly("outing:bob:1");
        assertThat(service.unreadCount("bob")).isEqualTo(1);
    }

    @Test
    void redeliveredSocialEventsAreStoredOnce() {
        for (int attempt = 0; attempt < 3; attempt++) {
            listener.onCommentCreated(new CommentCreatedEvent("c1", "POST", "post-1", "alice", "bob", null, now));
            listener.onPostTagged(new PostTaggedEvent("post-1", "alice", "carol", now));
            listener.onFollow(new FollowEvent("alice", "bob", now));
        }
        assertThat(repository.count()).isEqualTo(3);
        assertThat(service.unreadCount("bob")).isEqualTo(2);
        assertThat(service.unreadCount("carol")).isEqualTo(1);
    }

    @Test
    void eachUserListsOnlyTheirOwnAndCannotTouchSomeoneElses() {
        listener.onCommentCreated(new CommentCreatedEvent("c1", "POST", "post-1", "alice", "bob", null, now));
        listener.onPostTagged(new PostTaggedEvent("post-1", "alice", "carol", now));
        var page = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));

        assertThat(service.getMyNotifications("bob", page).getContent()).extracting(NotificationResponse::id)
                .containsExactly("comment:c1");
        assertThat(service.getMyNotifications("carol", page).getContent()).extracting(NotificationResponse::id)
                .containsExactly("tag:post-1:carol");
        assertThat(service.getMyNotifications("eve", page).getContent()).isEmpty();

        assertThatThrownBy(() -> service.markRead("comment:c1", "carol")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.delete("comment:c1", "eve")).isInstanceOf(ResourceNotFoundException.class);
        service.markAllRead("carol");
        assertThat(repository.findById("comment:c1").orElseThrow().isRead()).isFalse();
        assertThat(repository.count()).isEqualTo(2);
    }

    @Test
    void unreadCountLeavesOutBlockedActorsButKeepsSystemNotifications() {
        listener.onCommentCreated(new CommentCreatedEvent("c1", "POST", "post-1", "alice", "bob", null, now));
        listener.onCommentCreated(new CommentCreatedEvent("c2", "POST", "post-1", "alice", "bob", null, now));
        listener.onFollow(new FollowEvent("carol", "bob", now));
        listener.onPostDiscarded(new com.socialapp.common.event.PostDiscardedEvent("e1", "pending", "proposal", "bob",
                "alice", "PROPOSAL_REJECTED", "Rejected", null, 2, now));
        listener.onCommentCreated(new CommentCreatedEvent("c3", "POST", "post-2", "alice", "dave", null, now));

        assertThat(repository.findUnreadActorIds("bob")).containsExactlyInAnyOrder("alice", "carol");
        NotificationService blocking = new NotificationService(repository, mock(SimpMessagingTemplate.class),
                TestAccess.blocking("bob:alice"));
        // 2 comments from alice are hidden; carol's follow and the system notification (actor alice) remain.
        assertThat(blocking.unreadCount("bob")).isEqualTo(2);
        assertThat(service.unreadCount("bob")).isEqualTo(4);
        assertThat(blocking.unreadCount("dave")).isEqualTo(1);
        assertThat(blocking.unreadCount("nobody")).isZero();
    }
}
