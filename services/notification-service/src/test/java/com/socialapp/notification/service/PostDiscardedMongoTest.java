package com.socialapp.notification.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.notification.document.Notification;
import com.socialapp.notification.event.NotificationEventListener;
import com.socialapp.notification.repository.NotificationRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real MongoDB _id uniqueness, using a fresh database owned by each test. */
@EnabledIfEnvironmentVariable(named = "NOTIFICATION_TEST_MONGO_URI", matches = "mongodb://.*")
class PostDiscardedMongoTest {
    private MongoClient client;
    private MongoTemplate mongo;
    private NotificationRepository repository;
    private SimpMessagingTemplate messaging;
    private NotificationEventListener listener;
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");

    @BeforeEach
    void setup() {
        client = MongoClients.create(System.getenv("NOTIFICATION_TEST_MONGO_URI"));
        mongo = new MongoTemplate(client, "se214_25_test_" + UUID.randomUUID().toString().replace("-", ""));
        repository = new MongoRepositoryFactory(mongo).getRepository(NotificationRepository.class);
        messaging = mock(SimpMessagingTemplate.class);
        listener = new NotificationEventListener(new NotificationService(repository, messaging));
    }

    @AfterEach
    void cleanup() {
        if (mongo != null) mongo.getDb().drop();
        if (client != null) client.close();
    }

    private PostDiscardedEvent event() {
        return new PostDiscardedEvent("event-1", "post", "proposal", "author", "admin", "REVIEW_COOLDOWN",
                "Cooldown", now.plusSeconds(86400), 2, now);
    }

    @Test
    void replayCreatesOneDocumentAndKeepsPreviouslyReadNotification() {
        listener.onPostDiscarded(event());
        Notification first = repository.findById("post-discarded:event-1").orElseThrow();
        first.setRead(true);
        repository.save(first);
        listener.onPostDiscarded(event());
        assertThat(repository.count()).isEqualTo(1);
        Notification replay = repository.findById(first.getId()).orElseThrow();
        assertThat(replay.isRead()).isTrue();
        assertThat(replay.getRecipientId()).isEqualTo("author");
        assertThat(replay.getMessage()).contains("2026-11-22T00:00:00Z");
        assertThat(repository.countByRecipientIdAndReadFalse("author")).isZero();
    }

    @Test
    void pushFailureAfterPersistenceIsRetryableWithoutDuplicateDocument() {
        doThrow(new IllegalStateException("Websocket unavailable")).doNothing()
                .when(messaging).convertAndSendToUser(eq("author"), eq("/queue/notifications"), any(Notification.class));
        assertThatThrownBy(() -> listener.onPostDiscarded(event())).isInstanceOf(IllegalStateException.class);
        assertThat(repository.count()).isEqualTo(1);
        listener.onPostDiscarded(event());
        assertThat(repository.count()).isEqualTo(1);
        verify(messaging, times(2)).convertAndSendToUser(eq("author"), eq("/queue/notifications"), any(Notification.class));
    }

    @Test
    void simultaneousDeliveryUsesMongoPrimaryKeyForDeduplication() throws Exception {
        // Explicitly create the collection before racing inserts; the race under
        // test is event delivery, not MongoDB collection initialization.
        mongo.createCollection(Notification.class);
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        try {
            java.util.concurrent.Callable<Integer> receive = () -> {
                ready.countDown();
                if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Race did not start");
                listener.onPostDiscarded(event());
                return 1;
            };
            var a = executor.submit(receive);
            var b = executor.submit(receive);
            assertThat(a.get(15, TimeUnit.SECONDS) + b.get(15, TimeUnit.SECONDS)).isEqualTo(2);
            assertThat(repository.count()).isEqualTo(1);
            assertThat(repository.countByRecipientIdAndReadFalse("author")).isEqualTo(1);
        } finally { executor.shutdownNow(); }
    }
}
