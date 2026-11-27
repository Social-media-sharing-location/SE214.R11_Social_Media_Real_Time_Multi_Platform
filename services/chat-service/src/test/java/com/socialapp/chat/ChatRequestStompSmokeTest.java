package com.socialapp.chat;

import com.socialapp.chat.client.ChatFanpageClient;
import com.socialapp.chat.client.UserRelationshipClient;
import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.document.Message;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * SE214-44 (#84) native MongoDB + real WebSocket STOMP smoke suite:
 * runs the real chat-service on a random port against a real MongoDB instance (verifying the
 * partial unique index {@code one_pending_per_pair} and concurrent atomic {@code findAndModify}
 * decisions). Run with {@code RUN_NATIVE_MONGO_TESTS=true} and {@code CHAT_TEST_MONGO_URI=mongodb://host:port}.
 */
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_MONGO_TESTS", matches = "true")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.cloud.config.enabled=false",
            "spring.config.import=",
            "eureka.client.enabled=false",
            "spring.cloud.discovery.enabled=false",
            "management.tracing.enabled=false",
            "CORS_ALLOWED_ORIGINS=http://localhost:3000",
            "stomp.limits.send-burst=100"
        })
class ChatRequestStompSmokeTest {

    private static final String DATABASE = "chat_smoke_" + UUID.randomUUID().toString().replace("-", "");
    private static MongoTemplate cleanup;

    @DynamicPropertySource
    static void mongo(DynamicPropertyRegistry registry) {
        String base = System.getenv().getOrDefault("CHAT_TEST_MONGO_URI", "mongodb://127.0.0.1:27017");
        registry.add("spring.data.mongodb.uri", () -> base.replaceAll("/+$", "") + "/" + DATABASE);
    }

    @LocalServerPort
    private int port;
    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private MongoTemplate mongo;

    @MockBean
    private UserRelationshipClient relationships;
    @MockBean
    private ChatFanpageClient fanpages;
    @MockBean
    private KafkaTemplate<String, Object> kafkaTemplate;
    @MockBean(answer = Answers.RETURNS_DEEP_STUBS)
    private StringRedisTemplate redis;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String friendA = "friend-a-" + run;
    private final String friendB = "friend-b-" + run;
    private final String stranger = "stranger-" + run;
    private final String follower = "follower-" + run;
    private final String user = "user-" + run;
    private final String manager = "manager-" + run;
    private final String page = "page-" + run;
    private final String unverifiedPage = "unverified-" + run;
    private final String colleague = "colleague-" + run;

    @BeforeEach
    void relationships() {
        cleanup = mongo;
        when(relationships.get(anyString(), anyString()))
                .thenReturn(new UserRelationshipClient.Relationship(false, false));
        when(relationships.get(friendA, friendB))
                .thenReturn(new UserRelationshipClient.Relationship(false, true));
        when(relationships.get(friendB, friendA))
                .thenReturn(new UserRelationshipClient.Relationship(false, true));
        when(fanpages.chatAccess(anyString(), anyString()))
                .thenReturn(new ChatFanpageClient.ChatAccess(false, false));
        when(fanpages.chatAccess(page, manager))
                .thenReturn(new ChatFanpageClient.ChatAccess(true, true));
        when(fanpages.chatAccess(page, colleague))
                .thenReturn(new ChatFanpageClient.ChatAccess(true, true));
        when(fanpages.chatAccess(page, user))
                .thenReturn(new ChatFanpageClient.ChatAccess(true, false));
        when(fanpages.chatManagers(anyString())).thenReturn(List.of());
        when(fanpages.chatManagers(page)).thenReturn(List.of(manager, colleague));
    }

    @AfterAll
    static void dropDatabase() {
        if (cleanup != null) {
            cleanup.getDb().drop();
        }
    }

    @Test
    void duplicateRequestsAndConcurrentAcceptsOpenExactlyOneConversation() throws Exception {
        try (Client u = connect(user); Client s = connect(stranger)) {
            List<ResponseEntity<Map<String, Object>>> sends = concurrently(6,
                    () -> post(stranger, "/api/chat/requests", Map.of("recipientId", user)));
            Set<Object> ids = new HashSet<>();
            sends.forEach(response -> {
                assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
                ids.add(data(response).get("id"));
            });
            assertThat(ids).hasSize(1);
            assertThat(mongo.indexOps(ChatRequest.class).getIndexInfo())
                    .anySatisfy(index -> {
                        assertThat(index.getName()).isEqualTo("one_pending_per_pair");
                        assertThat(index.isUnique()).isTrue();
                        assertThat(index.getPartialFilterExpression()).contains("PENDING");
                    });
            assertThat(mongo.count(Query.query(Criteria.where("senderId").is(stranger).and("status").is("PENDING")),
                    ChatRequest.class)).isEqualTo(1);
            String requestId = (String) ids.iterator().next();
            assertThat(u.requests.poll(5, TimeUnit.SECONDS)).containsEntry("id", requestId).containsEntry("status", "PENDING");

            List<ResponseEntity<Map<String, Object>>> accepts = concurrently(8,
                    () -> post(user, "/api/chat/requests/" + requestId + "/accept", Map.of()));
            Set<Object> conversations = new HashSet<>();
            accepts.forEach(response -> {
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                conversations.add(data(response).get("conversationId"));
            });
            assertThat(conversations).hasSize(1).doesNotContainNull();
            assertThat(mongo.count(Query.query(Criteria.where("participantIds").all(stranger, user)), Conversation.class))
                    .isEqualTo(1);
            assertThat(s.requests.poll(5, TimeUnit.SECONDS)).containsEntry("status", "ACCEPTED");
            assertThat(s.requests.poll(300, TimeUnit.MILLISECONDS)).isNull();

            String conversationId = (String) conversations.iterator().next();
            s.send(conversationId, "cảm ơn đã chấp nhận", "c-2");
            assertThat(u.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "cảm ơn đã chấp nhận");
        }
    }

    @Test
    void rejectOpensNothingAndAcceptRejectRaceHasOneOutcome() throws Exception {
        String requestId = (String) data(post(stranger, "/api/chat/requests", Map.of("recipientId", user))).get("id");
        assertThat(post(stranger, "/api/chat/requests/" + requestId + "/accept", Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(data(post(user, "/api/chat/requests/" + requestId + "/reject", Map.of())))
                .containsEntry("status", "REJECTED");
        assertThat(post(user, "/api/chat/requests/" + requestId + "/accept", Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(mongo.count(Query.query(Criteria.where("participantIds").all(stranger, user)), Conversation.class))
                .isZero();

        String raced = (String) data(post(follower, "/api/chat/requests", Map.of("recipientId", user))).get("id");
        List<ResponseEntity<Map<String, Object>>> outcomes = concurrently(6, new Callable<>() {
            private int calls;

            @Override
            public synchronized ResponseEntity<Map<String, Object>> call() {
                String action = calls++ % 2 == 0 ? "accept" : "reject";
                return post(user, "/api/chat/requests/" + raced + "/" + action, Map.of());
            }
        });
        ChatRequest stored = mongo.findById(raced, ChatRequest.class);
        assertThat(stored.getStatus()).isIn(ChatRequestStatus.ACCEPTED, ChatRequestStatus.REJECTED);
        long conversations = mongo.count(
                Query.query(Criteria.where("participantIds").all(follower, user)), Conversation.class);
        assertThat(conversations).isEqualTo(stored.getStatus() == ChatRequestStatus.ACCEPTED ? 1 : 0);
        outcomes.forEach(response -> assertThat(response.getStatusCode()).isIn(HttpStatus.OK, HttpStatus.CONFLICT));
    }

    @Test
    void officialFanpageRequestAndBlockKeepHistoryWhileRefusingNewMessages() throws Exception {
        assertThat(post(manager, "/api/chat/requests", Map.of("recipientId", user, "fanpageId", unverifiedPage))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        String requestId = (String) data(post(manager, "/api/chat/requests",
                Map.of("recipientId", user, "fanpageId", page))).get("id");
        String convId = (String) data(post(user, "/api/chat/requests/" + requestId + "/accept", Map.of()))
                .get("conversationId");

        try (Client m = connect(manager); Client c = connect(colleague); Client u = connect(user)) {
            m.send(convId, "Fanpage xin chào", "c-4");
            assertThat(u.messages.poll(5, TimeUnit.SECONDS))
                    .containsEntry("senderId", page)
                    .doesNotContainKey("actingUserId");
            assertThat(c.messages.poll(5, TimeUnit.SECONDS)).containsEntry("senderId", page);
        }

        String friendConv = (String) data(post(friendA, "/api/chat/conversations",
                Map.of("participantIds", List.of(friendB)))).get("id");
        try (Client a = connect(friendA); Client b = connect(friendB)) {
            a.send(friendConv, "trước khi chặn", "c-7");
            assertThat(b.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "trước khi chặn");
            when(relationships.get(friendA, friendB)).thenReturn(new UserRelationshipClient.Relationship(true, false));
            when(relationships.get(friendB, friendA)).thenReturn(new UserRelationshipClient.Relationship(true, false));

            a.send(friendConv, "sau khi chặn", "c-8");
            assertThat(a.errors.poll(5, TimeUnit.SECONDS)).containsEntry("code", "BLOCKED");
        }
        assertThat(mongo.count(Query.query(Criteria.where("conversationId").is(friendConv)), Message.class))
                .isEqualTo(1);
    }

    private ResponseEntity<Map<String, Object>> post(String userId, String path, Object body) {
        return rest.exchange(
                path, HttpMethod.POST, new HttpEntity<>(body, headers(userId)), new ParameterizedTypeReference<>() {});
    }

    private static HttpHeaders headers(String userId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", userId);
        headers.set("X-User-Roles", "USER");
        return headers;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(ResponseEntity<Map<String, Object>> response) {
        assertThat(response.getBody()).isNotNull();
        return (Map<String, Object>) response.getBody().get("data");
    }

    private static <T> List<T> concurrently(int count, Callable<T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Client connect(String userId) throws Exception {
        WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
        stomp.setMessageConverter(new MappingJackson2MessageConverter());
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.add("X-User-Id", userId);
        StompSession session = stomp.connectAsync(
                        "ws://localhost:" + port + "/ws/websocket",
                        handshake,
                        new StompSessionHandlerAdapter() {})
                .get(10, TimeUnit.SECONDS);
        Client client = new Client(stomp, session);
        client.subscribe("/user/queue/messages", client.messages);
        client.subscribe("/user/queue/errors", client.errors);
        client.subscribe("/user/queue/chat-requests", client.requests);
        Thread.sleep(150);
        return client;
    }

    private static final class Client implements AutoCloseable {
        private final WebSocketStompClient stomp;
        private final StompSession session;
        private final BlockingQueue<Map<String, Object>> messages = new LinkedBlockingQueue<>();
        private final BlockingQueue<Map<String, Object>> errors = new LinkedBlockingQueue<>();
        private final BlockingQueue<Map<String, Object>> requests = new LinkedBlockingQueue<>();

        private Client(WebSocketStompClient stomp, StompSession session) {
            this.stomp = stomp;
            this.session = session;
        }

        private void subscribe(String destination, BlockingQueue<Map<String, Object>> sink) {
            session.subscribe(destination, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return Map.class;
                }

                @Override
                @SuppressWarnings("unchecked")
                public void handleFrame(StompHeaders headers, Object payload) {
                    sink.add((Map<String, Object>) payload);
                }
            });
        }

        private void send(String conversationId, String content, String clientMessageId) {
            Map<String, Object> body = new HashMap<>();
            body.put("conversationId", conversationId);
            body.put("content", content);
            body.put("clientMessageId", clientMessageId);
            session.send("/app/chat.send", body);
        }

        @Override
        public void close() {
            if (session.isConnected()) {
                session.disconnect();
            }
            stomp.stop();
        }
    }
}
