package com.socialapp.chat.repository;

import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.service.ChatService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.data.repository.core.support.RepositoryComposition.RepositoryFragments;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SE214-155: group membership writes against a real MongoDB. Run with {@code RUN_NATIVE_MONGO_TESTS=true}
 * and {@code CHAT_TEST_MONGO_URI=mongodb://host:port}.
 */
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_MONGO_TESTS", matches = "true")
class GroupConversationMongoTest {

    private static MongoTemplate mongo;
    private static ConversationRepository repository;
    private static ChatService service;

    @BeforeAll
    static void connect() {
        String base = System.getenv().getOrDefault("CHAT_TEST_MONGO_URI", "mongodb://127.0.0.1:27017");
        mongo = new MongoTemplate(new SimpleMongoClientDatabaseFactory(base.replaceAll("/+$", "")
                + "/chat_group_" + UUID.randomUUID().toString().replace("-", "")));
        repository = new MongoRepositoryFactory(mongo)
                .getRepository(ConversationRepository.class, RepositoryFragments.just(new ConversationUpdatesImpl(mongo)));
        service = new ChatService(repository, null, null, null);
    }

    @AfterAll
    static void dropDatabase() {
        if (mongo != null) {
            mongo.getDb().drop();
        }
    }

    private static String newGroup(String owner, String... others) {
        List<String> members = new ArrayList<>(List.of(others));
        members.add(0, owner);
        return repository.save(Conversation.builder().type(ConversationType.GROUP).name("Team")
                .ownerId(owner).participantIds(members).build()).getId();
    }

    @Test
    void metadataWritesAfterALeaveDoNotBringTheMemberBack() {
        String id = newGroup("alice", "bob", "carol");
        Instant at = Instant.parse("2026-12-19T10:00:00Z");

        service.leaveGroup(id, "bob");
        repository.updateLastMessage(id, "hi", at);
        repository.updateLastReadAt(id, "carol", at);
        repository.updateLastReadAt(id, "carol", at.minusSeconds(60));

        Conversation stored = repository.findById(id).orElseThrow();
        assertThat(stored.getParticipantIds()).containsExactly("alice", "carol");
        assertThat(stored.getOwnerId()).isEqualTo("alice");
        assertThat(stored.getLastMessagePreview()).isEqualTo("hi");
        assertThat(stored.getLastMessageAt()).isEqualTo(at);
        assertThat(stored.lastReadAtFor("carol")).isEqualTo(at);
    }

    @Test
    void concurrentLeavesAndMessagesKeepMembershipAndOwnerConsistent() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            for (int round = 0; round < 40; round++) {
                String id = newGroup("alice", "bob", "carol", "dave", "erin");
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> tasks = new ArrayList<>();
                for (String leaver : List.of("alice", "bob", "carol")) {
                    tasks.add(pool.submit(() -> { start.await(); service.leaveGroup(id, leaver); return null; }));
                }
                for (int sender = 0; sender < 2; sender++) {
                    tasks.add(pool.submit(() -> {
                        start.await();
                        for (int i = 0; i < 10; i++) {
                            repository.updateLastMessage(id, "m" + i, Instant.now());
                        }
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> task : tasks) {
                    task.get();
                }
                Conversation stored = repository.findById(id).orElseThrow();
                assertThat(stored.getParticipantIds()).containsExactly("dave", "erin");
                assertThat(stored.getOwnerId()).isIn("dave", "erin");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void everyoneLeavingAtOnceRemovesTheGroup() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            for (int round = 0; round < 40; round++) {
                String id = newGroup("alice", "bob", "carol");
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> tasks = new ArrayList<>();
                for (String leaver : List.of("alice", "bob", "carol")) {
                    tasks.add(pool.submit(() -> { start.await(); service.leaveGroup(id, leaver); return null; }));
                }
                start.countDown();
                for (Future<?> task : tasks) {
                    task.get();
                }
                assertThat(repository.existsById(id)).isFalse();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
