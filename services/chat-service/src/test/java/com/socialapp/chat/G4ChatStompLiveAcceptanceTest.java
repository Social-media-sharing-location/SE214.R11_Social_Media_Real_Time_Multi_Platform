package com.socialapp.chat;

import com.socialapp.chat.client.ChatFanpageClient;
import com.socialapp.chat.client.UserRelationshipClient;
import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.document.Message;
import com.socialapp.chat.repository.ChatRequestRepository;
import com.socialapp.chat.repository.ChatRequestStore;
import com.socialapp.chat.repository.ConversationRepository;
import com.socialapp.chat.repository.MessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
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
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * SE214-47 (Issue #87) Gate G4 Live WebSocket STOMP 1.2 acceptance suite (AT-35, AT-36, AT-37):
 * executes on CI with 0 skipped against the real chat-service embedded servlet + WebSocket STOMP
 * container on a random port, verifying live messaging, reconnect de-duplication, stranger/follower
 * request-reject-retry-accept flow, Official Fanpage identity isolation & manager revocation,
 * bidirectional Block, and unauthorized handshake/subscription rejection.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.cloud.config.enabled=false",
                "spring.config.import=",
                "eureka.client.enabled=false",
                "spring.cloud.discovery.enabled=false",
                "management.tracing.enabled=false",
                "spring.autoconfigure.exclude="
                        + "org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.mongo.MongoDataAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.mongo.MongoRepositoriesAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration",
                "CORS_ALLOWED_ORIGINS=http://localhost:3000",
                "stomp.limits.send-burst=100"
        })
class G4ChatStompLiveAcceptanceTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @MockBean
    private ChatRequestRepository requestRepository;
    @MockBean
    private ChatRequestStore requestStore;
    @MockBean
    private ConversationRepository conversationRepository;
    @MockBean
    private MessageRepository messageRepository;
    @MockBean
    private UserRelationshipClient relationships;
    @MockBean
    private ChatFanpageClient fanpages;
    @MockBean
    private KafkaTemplate<String, Object> kafkaTemplate;
    @MockBean(answer = Answers.RETURNS_DEEP_STUBS)
    private StringRedisTemplate redis;

    private final Map<String, ChatRequest> requestDb = new ConcurrentHashMap<>();
    private final Map<String, Conversation> conversationDb = new ConcurrentHashMap<>();
    private final List<Message> messageDb = new CopyOnWriteArrayList<>();

    private String run;
    private String friendA;
    private String friendB;
    private String observer;
    private String stranger;
    private String follower;
    private String recipient;
    private String ownerA;
    private String managerA;
    private String pageOfficial;
    private String pagePending;

    @BeforeEach
    void setUp() {
        requestDb.clear();
        conversationDb.clear();
        messageDb.clear();

        run = UUID.randomUUID().toString().substring(0, 8);
        friendA = "g4-friend-a-" + run;
        friendB = "g4-friend-b-" + run;
        observer = "g4-observer-" + run;
        stranger = "g4-stranger-" + run;
        follower = "g4-follower-" + run;
        recipient = "g4-recipient-" + run;
        ownerA = "g4-owner-a-" + run;
        managerA = "g4-manager-a-" + run;
        pageOfficial = "g4-page-official-" + run;
        pagePending = "g4-page-pending-" + run;

        wireInMemoryStores();

        when(relationships.get(anyString(), anyString()))
                .thenReturn(new UserRelationshipClient.Relationship(false, false));
        when(relationships.get(friendA, friendB))
                .thenReturn(new UserRelationshipClient.Relationship(false, true));
        when(relationships.get(friendB, friendA))
                .thenReturn(new UserRelationshipClient.Relationship(false, true));

        when(fanpages.chatAccess(anyString(), anyString()))
                .thenReturn(new ChatFanpageClient.ChatAccess(false, false));
        when(fanpages.chatAccess(pageOfficial, ownerA))
                .thenReturn(new ChatFanpageClient.ChatAccess(true, true));
        when(fanpages.chatAccess(pageOfficial, managerA))
                .thenReturn(new ChatFanpageClient.ChatAccess(true, true));
        when(fanpages.chatAccess(pageOfficial, recipient))
                .thenReturn(new ChatFanpageClient.ChatAccess(true, false));
        when(fanpages.chatManagers(anyString())).thenReturn(List.of());
        when(fanpages.chatManagers(pageOfficial)).thenReturn(List.of(ownerA, managerA));
    }

    @Test
    void ac2_friendsExchangeLiveStompWithoutObserverLeakAndReconnectDeliversOnceWithoutDuplicates() throws Exception {
        ResponseEntity<Map<String, Object>> created = post(friendA, "/api/chat/conversations",
                Map.of("participantIds", List.of(friendB)));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String convId = (String) data(created).get("id");

        try (StompClient a = connect(friendA); StompClient obs = connect(observer)) {
            // Session 1 for friendB receives live M1 without leaking to observer
            try (StompClient b1 = connect(friendB)) {
                a.send(convId, "Tin nhắn 1 trước reconnect", "g4-m1");
                Map<String, Object> m1 = b1.messages.poll(5, TimeUnit.SECONDS);
                assertThat(m1).isNotNull()
                        .containsEntry("conversationId", convId)
                        .containsEntry("senderId", friendA)
                        .containsEntry("content", "Tin nhắn 1 trước reconnect");
                assertThat(a.messages.poll(5, TimeUnit.SECONDS))
                        .containsEntry("content", "Tin nhắn 1 trước reconnect");
                assertThat(obs.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();
            }

            // While friendB is offline, friendA sends M2
            Thread.sleep(150);
            a.send(convId, "Tin nhắn 2 lúc mất kết nối", "g4-m2");
            assertThat(a.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "Tin nhắn 2 lúc mất kết nối");

            // Session 2 reconnects -> no spontaneous duplicate replay; history has 2 distinct messages;
            // M3 delivers exactly 1 frame (zero stale-session duplicate!).
            try (StompClient b2 = connect(friendB)) {
                assertThat(b2.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();

                @SuppressWarnings("unchecked")
                List<Map<String, Object>> history = (List<Map<String, Object>>) data(
                        get(friendB, "/api/chat/conversations/" + convId + "/messages?page=0&size=20")).get("content");
                assertThat(history).hasSize(2);
                assertThat(history).extracting(m -> m.get("id")).doesNotHaveDuplicates();

                a.send(convId, "Tin nhắn 3 sau reconnect", "g4-m3");
                Map<String, Object> m3 = b2.messages.poll(5, TimeUnit.SECONDS);
                assertThat(m3).isNotNull().containsEntry("content", "Tin nhắn 3 sau reconnect");
                assertThat(b2.messages.poll(400, TimeUnit.MILLISECONDS)).isNull();
                assertThat(obs.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();
            }
        }

        assertThat(messageDb.stream().filter(m -> convId.equals(m.getConversationId())).count()).isEqualTo(3);
    }

    @Test
    void ac2_strangerAndFollowerRequestRejectRetryAcceptAndOfficialFanpageIdentityIsolation() throws Exception {
        // 1. Direct DM from stranger or follow-only user is forbidden (AT-35)
        ResponseEntity<Map<String, Object>> strangerDm = post(stranger, "/api/chat/conversations",
                Map.of("participantIds", List.of(recipient)));
        assertThat(strangerDm.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(strangerDm.getBody()).containsEntry("code", "CHAT_REQUEST_REQUIRED");
        assertThat(post(follower, "/api/chat/conversations", Map.of("participantIds", List.of(recipient)))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 2. Request -> idempotent retry -> REJECT (0 conversations) -> retry -> ACCEPT -> live STOMP both ways
        try (StompClient r = connect(recipient); StompClient s = connect(stranger)) {
            ResponseEntity<Map<String, Object>> req1 = post(stranger, "/api/chat/requests",
                    Map.of("recipientId", recipient, "note", "Xin chào lần 1"));
            assertThat(req1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            String req1Id = (String) data(req1).get("id");
            assertThat(r.requests.poll(5, TimeUnit.SECONDS))
                    .containsEntry("id", req1Id).containsEntry("status", "PENDING");

            // Idempotent retry while PENDING returns 200 without duplicate STOMP push
            ResponseEntity<Map<String, Object>> idempotentRetry = post(stranger, "/api/chat/requests",
                    Map.of("recipientId", recipient, "note", "Xin chào lần 1"));
            assertThat(idempotentRetry.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(data(idempotentRetry)).containsEntry("id", req1Id);
            assertThat(r.requests.poll(250, TimeUnit.MILLISECONDS)).isNull();

            // REJECT opens no conversation and keeps DM forbidden
            ResponseEntity<Map<String, Object>> rejected = post(recipient, "/api/chat/requests/" + req1Id + "/reject", Map.of());
            assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(data(rejected)).containsEntry("status", "REJECTED").containsEntry("conversationId", null);
            assertThat(conversationDb.values()).noneMatch(c -> c.getParticipantIds().containsAll(List.of(stranger, recipient)));
            assertThat(post(stranger, "/api/chat/conversations", Map.of("participantIds", List.of(recipient)))
                    .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

            // Retry after REJECT creates new PENDING request -> ACCEPT opens conversation -> live STOMP works
            ResponseEntity<Map<String, Object>> req2 = post(stranger, "/api/chat/requests",
                    Map.of("recipientId", recipient, "note", "Xin chào lần 2"));
            assertThat(req2.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            String req2Id = (String) data(req2).get("id");
            assertThat(req2Id).isNotEqualTo(req1Id);
            assertThat(r.requests.poll(5, TimeUnit.SECONDS)).containsEntry("id", req2Id);

            ResponseEntity<Map<String, Object>> accepted = post(recipient, "/api/chat/requests/" + req2Id + "/accept", Map.of());
            assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
            String convId = (String) data(accepted).get("conversationId");
            assertThat(convId).isNotBlank();
            assertThat(s.requests.poll(5, TimeUnit.SECONDS))
                    .containsEntry("id", req2Id).containsEntry("status", "ACCEPTED");

            s.send(convId, "Xin chào sau khi chấp nhận", "g4-s1");
            assertThat(r.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "Xin chào sau khi chấp nhận");
            assertThat(s.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "Xin chào sau khi chấp nhận");
            r.send(convId, "Chào bạn nhé", "g4-r1");
            assertThat(s.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "Chào bạn nhé");
        }

        // 3. Unverified Fanpage refused; Official Fanpage sends under Fanpage identity & revoking manager stops access
        ResponseEntity<Map<String, Object>> unverified = post(ownerA, "/api/chat/requests",
                Map.of("recipientId", recipient, "fanpageId", pagePending));
        assertThat(unverified.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(unverified.getBody()).containsEntry("code", "FANPAGE_CHAT_NOT_ALLOWED");

        String pageReqId = (String) data(post(ownerA, "/api/chat/requests",
                Map.of("recipientId", recipient, "fanpageId", pageOfficial))).get("id");
        String pageConvId = (String) data(post(recipient, "/api/chat/requests/" + pageReqId + "/accept", Map.of()))
                .get("conversationId");
        assertThat(pageConvId).isEqualTo("dm-page:" + pageOfficial + ":" + recipient);

        try (StompClient own = connect(ownerA); StompClient mgr = connect(managerA); StompClient rec = connect(recipient)) {
            own.send(pageConvId, "Fanpage hỗ trợ bạn nhé", "g4-fp-1");
            Map<String, Object> toCustomer = rec.messages.poll(5, TimeUnit.SECONDS);
            assertThat(toCustomer)
                    .containsEntry("senderId", pageOfficial)
                    .containsEntry("content", "Fanpage hỗ trợ bạn nhé")
                    .doesNotContainKey("actingUserId");
            assertThat(mgr.messages.poll(5, TimeUnit.SECONDS)).containsEntry("senderId", pageOfficial);

            // Revoke managerA -> immediately blocked on STOMP send & REST read
            when(fanpages.chatAccess(pageOfficial, managerA)).thenReturn(new ChatFanpageClient.ChatAccess(true, false));
            when(fanpages.chatManagers(pageOfficial)).thenReturn(List.of(ownerA));

            mgr.send(pageConvId, "Cựu quản trị gửi trái phép", "g4-fp-revoked");
            assertThat(mgr.errors.poll(5, TimeUnit.SECONDS))
                    .containsEntry("status", 403)
                    .containsEntry("clientMessageId", "g4-fp-revoked");
            assertThat(rec.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();
            assertThat(get(managerA, "/api/chat/conversations/" + pageConvId + "/messages").getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void ac2_blockStopsBothDirectionsOverRestAndStompAndUnauthorizedWsHandshakeOrSubscribeFails() throws Exception {
        // 1. Friends exchange 1 message, then Block applies -> both directions blocked on STOMP, history preserved (AT-36/37)
        String convId = (String) data(post(friendA, "/api/chat/conversations",
                Map.of("participantIds", List.of(friendB)))).get("id");

        try (StompClient a = connect(friendA); StompClient b = connect(friendB)) {
            a.send(convId, "Tin trước khi block", "g4-pre-blk");
            assertThat(b.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "Tin trước khi block");
            assertThat(a.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "Tin trước khi block");

            when(relationships.get(friendA, friendB)).thenReturn(new UserRelationshipClient.Relationship(true, false));
            when(relationships.get(friendB, friendA)).thenReturn(new UserRelationshipClient.Relationship(true, false));

            a.send(convId, "Tin bị chặn A->B", "g4-blk-ab");
            assertThat(a.errors.poll(5, TimeUnit.SECONDS))
                    .containsEntry("code", "BLOCKED")
                    .containsEntry("status", 403)
                    .containsEntry("clientMessageId", "g4-blk-ab");
            assertThat(b.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();

            b.send(convId, "Tin bị chặn B->A", "g4-blk-ba");
            assertThat(b.errors.poll(5, TimeUnit.SECONDS))
                    .containsEntry("code", "BLOCKED")
                    .containsEntry("status", 403)
                    .containsEntry("clientMessageId", "g4-blk-ba");
            assertThat(a.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();

            // History before block remains readable
            ResponseEntity<Map<String, Object>> history = get(friendA, "/api/chat/conversations/" + convId + "/messages");
            assertThat(history.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(String.valueOf(history.getBody())).contains("Tin trước khi block");
        }
        assertThat(messageDb.stream().filter(m -> convId.equals(m.getConversationId())).count()).isEqualTo(1);

        // 2. WebSocket handshake without X-User-Id is rejected
        WebSocketStompClient rawClient = new WebSocketStompClient(new StandardWebSocketClient());
        rawClient.setMessageConverter(new MappingJackson2MessageConverter());
        try {
            assertThatThrownBy(() -> rawClient.connectAsync(
                            "ws://localhost:" + port + "/ws/websocket",
                            new WebSocketHttpHeaders(),
                            new StompSessionHandlerAdapter() {})
                    .get(5, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class);
        } finally {
            rawClient.stop();
        }

        // 3. Unauthorized STOMP subscribe destinations rejected by broker
        for (String forbiddenDest : List.of(
                "/user/" + friendB + "/queue/messages",
                "/user/" + friendB + "/queue/chat-requests",
                "/topic/messages")) {
            BlockingQueue<String> brokerErrors = new LinkedBlockingQueue<>();
            WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
            stomp.setMessageConverter(new MappingJackson2MessageConverter());
            WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
            handshake.add("X-User-Id", observer);
            StompSession session = stomp.connectAsync(
                    "ws://localhost:" + port + "/ws/websocket",
                    handshake,
                    new StompSessionHandlerAdapter() {
                        @Override
                        public void handleFrame(StompHeaders headers, Object payload) {
                            brokerErrors.add(String.valueOf(headers.getFirst("message")));
                        }

                        @Override
                        public void handleTransportError(StompSession s, Throwable ex) {
                            brokerErrors.add(ex.getMessage() == null ? "transport-closed" : ex.getMessage());
                        }
                    }).get(5, TimeUnit.SECONDS);
            try {
                session.subscribe(forbiddenDest, new StompFrameHandler() {
                    @Override
                    public Type getPayloadType(StompHeaders headers) {
                        return Map.class;
                    }

                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                    }
                });
                assertThat(brokerErrors.poll(5, TimeUnit.SECONDS))
                        .as("Broker must reject unauthorized destination %s", forbiddenDest)
                        .isNotNull();
            } finally {
                try {
                    if (session.isConnected()) {
                        session.disconnect();
                    }
                } catch (RuntimeException alreadyClosedByServer) {
                    // Expected when inbound guard rejects the frame and closes the session.
                }
                stomp.stop();
            }
        }
    }

    private void wireInMemoryStores() {
        lenient().when(requestRepository.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(requestDb.get(inv.<String>getArgument(0))));
        lenient().when(requestRepository.findFirstBySenderKeyAndRecipientIdAndStatus(anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    String rec = inv.getArgument(1);
                    ChatRequestStatus status = inv.getArgument(2);
                    return requestDb.values().stream()
                            .filter(r -> key.equals(r.getSenderKey()) && rec.equals(r.getRecipientId()) && r.getStatus() == status)
                            .findFirst();
                });
        lenient().when(requestRepository.existsPersonalBetween(anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    String a = inv.getArgument(0);
                    String b = inv.getArgument(1);
                    ChatRequestStatus status = inv.getArgument(2);
                    return requestDb.values().stream().anyMatch(r -> r.getFanpageId() == null
                            && r.getStatus() == status
                            && ((a.equals(r.getSenderId()) && b.equals(r.getRecipientId()))
                                    || (b.equals(r.getSenderId()) && a.equals(r.getRecipientId()))));
                });
        lenient().when(requestRepository.findByRecipientIdAndStatusOrderByCreatedAtDesc(anyString(), any()))
                .thenAnswer(inv -> requestDb.values().stream()
                        .filter(r -> inv.getArgument(0).equals(r.getRecipientId()) && r.getStatus() == inv.getArgument(1))
                        .sorted(Comparator.comparing(ChatRequest::getCreatedAt).reversed())
                        .toList());
        lenient().when(requestRepository.findBySenderIdAndStatusOrderByCreatedAtDesc(anyString(), any()))
                .thenAnswer(inv -> requestDb.values().stream()
                        .filter(r -> inv.getArgument(0).equals(r.getSenderId()) && r.getStatus() == inv.getArgument(1))
                        .sorted(Comparator.comparing(ChatRequest::getCreatedAt).reversed())
                        .toList());
        lenient().when(requestRepository.findByFanpageIdAndStatusOrderByCreatedAtDesc(anyString(), any()))
                .thenAnswer(inv -> requestDb.values().stream()
                        .filter(r -> inv.getArgument(0).equals(r.getFanpageId()) && r.getStatus() == inv.getArgument(1))
                        .sorted(Comparator.comparing(ChatRequest::getCreatedAt).reversed())
                        .toList());
        lenient().when(requestRepository.insert(any(ChatRequest.class)))
                .thenAnswer(inv -> {
                    ChatRequest candidate = inv.getArgument(0);
                    synchronized (requestDb) {
                        boolean dupPending = candidate.getStatus() == ChatRequestStatus.PENDING
                                && requestDb.values().stream().anyMatch(r -> r.getStatus() == ChatRequestStatus.PENDING
                                        && candidate.getSenderKey().equals(r.getSenderKey())
                                        && candidate.getRecipientId().equals(r.getRecipientId()));
                        if (dupPending || requestDb.containsKey(candidate.getId())) {
                            throw new DuplicateKeyException("one_pending_per_pair");
                        }
                        requestDb.put(candidate.getId(), candidate);
                        return candidate;
                    }
                });
        lenient().when(requestStore.decide(anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    String id = inv.getArgument(0);
                    String rec = inv.getArgument(1);
                    ChatRequestStatus target = inv.getArgument(2);
                    Instant at = inv.getArgument(3);
                    synchronized (requestDb) {
                        ChatRequest found = requestDb.get(id);
                        if (found == null || !rec.equals(found.getRecipientId())
                                || found.getStatus() != ChatRequestStatus.PENDING) {
                            return Optional.empty();
                        }
                        found.setStatus(target);
                        found.setRespondedAt(at);
                        return Optional.of(found);
                    }
                });
        lenient().doAnswer(inv -> {
            String id = inv.getArgument(0);
            String convId = inv.getArgument(1);
            synchronized (requestDb) {
                ChatRequest found = requestDb.get(id);
                if (found != null && found.getConversationId() == null) {
                    found.setConversationId(convId);
                }
            }
            return null;
        }).when(requestStore).attachConversation(anyString(), anyString());

        lenient().when(conversationRepository.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(conversationDb.get(inv.<String>getArgument(0))));
        lenient().when(conversationRepository.findPrivateConversations(anyString(), anyString()))
                .thenAnswer(inv -> {
                    String a = inv.getArgument(0);
                    String b = inv.getArgument(1);
                    return conversationDb.values().stream()
                            .filter(c -> c.getType() == ConversationType.PRIVATE
                                    && c.getFanpageId() == null
                                    && c.getParticipantIds().size() == 2
                                    && c.getParticipantIds().containsAll(List.of(a, b)))
                            .toList();
                });
        lenient().when(conversationRepository.findByParticipantIdsContaining(anyString()))
                .thenAnswer(inv -> conversationDb.values().stream()
                        .filter(c -> c.getParticipantIds().contains(inv.<String>getArgument(0)))
                        .toList());
        lenient().when(conversationRepository.findByFanpageIdAndParticipantIdsContaining(anyString(), anyString()))
                .thenAnswer(inv -> conversationDb.values().stream()
                        .filter(c -> inv.getArgument(0).equals(c.getFanpageId())
                                && c.getParticipantIds().contains(inv.<String>getArgument(1)))
                        .toList());
        lenient().when(conversationRepository.insert(any(Conversation.class)))
                .thenAnswer(inv -> {
                    Conversation c = inv.getArgument(0);
                    if (conversationDb.putIfAbsent(c.getId(), c) != null) {
                        throw new DuplicateKeyException("dup_conv");
                    }
                    return c;
                });
        lenient().doAnswer(inv -> {
            Conversation c = conversationDb.get(inv.<String>getArgument(0));
            c.setLastMessagePreview(inv.getArgument(1));
            c.setLastMessageAt(inv.getArgument(2));
            return null;
        }).when(conversationRepository).updateLastMessage(anyString(), any(), any());
        lenient().doAnswer(inv -> conversationDb.get(inv.<String>getArgument(0))
                        .recordLocalRead(inv.getArgument(1), inv.getArgument(2)))
                .when(conversationRepository).updateLastReadAt(anyString(), anyString(), any());
        lenient().when(conversationRepository.save(any(Conversation.class)))
                .thenAnswer(inv -> {
                    Conversation c = inv.getArgument(0);
                    conversationDb.put(c.getId(), c);
                    return c;
                });

        lenient().when(messageRepository.save(any(Message.class)))
                .thenAnswer(inv -> {
                    Message m = inv.getArgument(0);
                    messageDb.removeIf(existing -> existing.getId().equals(m.getId()));
                    messageDb.add(m);
                    return m;
                });
        lenient().when(messageRepository.findByConversationIdOrderBySentAtDesc(anyString(), any(Pageable.class)))
                .thenAnswer(inv -> {
                    String cid = inv.getArgument(0);
                    Pageable pageable = inv.getArgument(1);
                    List<Message> found = messageDb.stream()
                            .filter(m -> cid.equals(m.getConversationId()))
                            .sorted(Comparator.comparing(Message::getSentAt).reversed())
                            .toList();
                    return new PageImpl<>(found, pageable, found.size());
                });
    }

    private ResponseEntity<Map<String, Object>> post(String userId, String path, Object body) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers(userId)),
                new ParameterizedTypeReference<>() {});
    }

    private ResponseEntity<Map<String, Object>> get(String userId, String path) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(userId)),
                new ParameterizedTypeReference<>() {});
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
        assertThat(response.getBody()).as("body of %s", response.getStatusCode()).isNotNull();
        return (Map<String, Object>) response.getBody().get("data");
    }

    private StompClient connect(String userId) throws Exception {
        WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
        stomp.setMessageConverter(new MappingJackson2MessageConverter());
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.add("X-User-Id", userId);
        StompSession session = stomp.connectAsync(
                        "ws://localhost:" + port + "/ws/websocket",
                        handshake,
                        new StompSessionHandlerAdapter() {})
                .get(10, TimeUnit.SECONDS);
        StompClient client = new StompClient(stomp, session);
        client.subscribe("/user/queue/messages", client.messages);
        client.subscribe("/user/queue/errors", client.errors);
        client.subscribe("/user/queue/chat-requests", client.requests);
        Thread.sleep(150);
        return client;
    }

    private static final class StompClient implements AutoCloseable {
        private final WebSocketStompClient stomp;
        private final StompSession session;
        private final BlockingQueue<Map<String, Object>> messages = new LinkedBlockingQueue<>();
        private final BlockingQueue<Map<String, Object>> errors = new LinkedBlockingQueue<>();
        private final BlockingQueue<Map<String, Object>> requests = new LinkedBlockingQueue<>();

        private StompClient(WebSocketStompClient stomp, StompSession session) {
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
