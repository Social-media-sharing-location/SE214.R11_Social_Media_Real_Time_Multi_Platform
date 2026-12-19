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
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.time.Instant;
import java.util.ArrayList;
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
 * SE214-44 (#84) CI-executed real HTTP + WebSocket STOMP 1.2 integration suite:
 * boots the real ChatServiceApplication servlet/WebSocket container on a random port, exercises
 * UserHandshakeInterceptor, ChatStompInboundGuard, ChatStompController, ChatController and
 * ChatRequestController end-to-end over real TCP WebSocket frames.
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
class ChatWebSocketStompIntegrationTest {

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
    private String stranger;
    private String follower;
    private String user;
    private String manager;
    private String colleague;
    private String page;

    @BeforeEach
    void setUpInMemoryBackingStore() {
        requestDb.clear();
        conversationDb.clear();
        messageDb.clear();

        run = UUID.randomUUID().toString().substring(0, 8);
        friendA = "friend-a-" + run;
        friendB = "friend-b-" + run;
        stranger = "stranger-" + run;
        follower = "follower-" + run;
        user = "user-" + run;
        manager = "manager-" + run;
        colleague = "colleague-" + run;
        page = "page-" + run;

        wireRepositories();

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

    private void wireRepositories() {
        lenient().when(requestRepository.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(requestDb.get(inv.<String>getArgument(0))));
        lenient().when(requestRepository.findFirstBySenderKeyAndRecipientIdAndStatus(anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    String key = inv.getArgument(0);
                    String recipient = inv.getArgument(1);
                    ChatRequestStatus status = inv.getArgument(2);
                    return requestDb.values().stream()
                            .filter(r -> key.equals(r.getSenderKey())
                                    && recipient.equals(r.getRecipientId())
                                    && r.getStatus() == status)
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
                .thenAnswer(inv -> {
                    String recipient = inv.getArgument(0);
                    ChatRequestStatus status = inv.getArgument(1);
                    return requestDb.values().stream()
                            .filter(r -> recipient.equals(r.getRecipientId()) && r.getStatus() == status)
                            .sorted(Comparator.comparing(ChatRequest::getCreatedAt).reversed())
                            .toList();
                });
        lenient().when(requestRepository.findBySenderIdAndStatusOrderByCreatedAtDesc(anyString(), any()))
                .thenAnswer(inv -> {
                    String sender = inv.getArgument(0);
                    ChatRequestStatus status = inv.getArgument(1);
                    return requestDb.values().stream()
                            .filter(r -> sender.equals(r.getSenderId()) && r.getStatus() == status)
                            .sorted(Comparator.comparing(ChatRequest::getCreatedAt).reversed())
                            .toList();
                });
        lenient().when(requestRepository.findByFanpageIdAndStatusOrderByCreatedAtDesc(anyString(), any()))
                .thenAnswer(inv -> {
                    String fp = inv.getArgument(0);
                    ChatRequestStatus status = inv.getArgument(1);
                    return requestDb.values().stream()
                            .filter(r -> fp.equals(r.getFanpageId()) && r.getStatus() == status)
                            .sorted(Comparator.comparing(ChatRequest::getCreatedAt).reversed())
                            .toList();
                });
        lenient().when(requestRepository.insert(any(ChatRequest.class)))
                .thenAnswer(inv -> {
                    ChatRequest candidate = inv.getArgument(0);
                    synchronized (requestDb) {
                        boolean dupPending = candidate.getStatus() == ChatRequestStatus.PENDING
                                && requestDb.values().stream().anyMatch(r ->
                                        r.getStatus() == ChatRequestStatus.PENDING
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
                    String recipient = inv.getArgument(1);
                    ChatRequestStatus target = inv.getArgument(2);
                    Instant at = inv.getArgument(3);
                    synchronized (requestDb) {
                        ChatRequest found = requestDb.get(id);
                        if (found == null
                                || !recipient.equals(found.getRecipientId())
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
                .thenAnswer(inv -> {
                    String uid = inv.getArgument(0);
                    return conversationDb.values().stream()
                            .filter(c -> c.getParticipantIds().contains(uid))
                            .toList();
                });
        lenient().when(conversationRepository.findByFanpageIdAndParticipantIdsContaining(anyString(), anyString()))
                .thenAnswer(inv -> {
                    String fp = inv.getArgument(0);
                    String pid = inv.getArgument(1);
                    return conversationDb.values().stream()
                            .filter(c -> fp.equals(c.getFanpageId()) && c.getParticipantIds().contains(pid))
                            .toList();
                });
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

    @Test
    void ac1_friendsOpenDmAndExchangeMessagesWhileStrangersAndFollowersAreRefusedOverStomp() throws Exception {
        ResponseEntity<Map<String, Object>> created =
                post(friendA, "/api/chat/conversations", Map.of("participantIds", List.of(friendB)));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String convId = (String) data(created).get("id");

        try (Client a = connect(friendA); Client b = connect(friendB); Client eve = connect("eve-" + run)) {
            a.send(convId, "chào bạn bè", "m-friend-1");
            assertThat(b.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "chào bạn bè");
            assertThat(a.errors.poll(200, TimeUnit.MILLISECONDS)).isNull();
            assertThat(eve.messages.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }

        // Stranger and follow-only user cannot open an active DM without an accepted request (AT-35).
        ResponseEntity<Map<String, Object>> strangerDm =
                post(stranger, "/api/chat/conversations", Map.of("participantIds", List.of(user)));
        assertThat(strangerDm.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(strangerDm.getBody()).containsEntry("code", "CHAT_REQUEST_REQUIRED");
        assertThat(post(follower, "/api/chat/conversations", Map.of("participantIds", List.of(user))).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Even if a legacy conversation existed before unfriend, STOMP send is refused and never saved/broadcast.
        Conversation legacy = Conversation.builder()
                .id("legacy-" + run)
                .type(ConversationType.PRIVATE)
                .participantIds(new ArrayList<>(List.of(stranger, user)))
                .build();
        conversationDb.put(legacy.getId(), legacy);

        try (Client s = connect(stranger); Client u = connect(user)) {
            s.send(legacy.getId(), "tin chưa xin phép", "draft-unaccepted");
            Map<String, Object> err = s.errors.poll(5, TimeUnit.SECONDS);
            assertThat(err)
                    .containsEntry("status", 403)
                    .containsEntry("code", "CHAT_REQUEST_REQUIRED")
                    .containsEntry("clientMessageId", "draft-unaccepted");
            assertThat(u.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
        }
        assertThat(messageDb).noneMatch(m -> legacy.getId().equals(m.getConversationId()));
    }

    @Test
    void ac2_acceptRejectAndBlockPreserveHistoryWhileBlockingNewRequestsAndMessages() throws Exception {
        // 1. Reject opens no conversation; retry request after reject creates a new PENDING request.
        try (Client u = connect(user); Client s = connect(stranger)) {
            ResponseEntity<Map<String, Object>> firstReq =
                    post(stranger, "/api/chat/requests", Map.of("recipientId", user, "note", "lần 1"));
            assertThat(firstReq.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            String firstId = (String) data(firstReq).get("id");
            assertThat(u.requests.poll(5, TimeUnit.SECONDS))
                    .containsEntry("id", firstId)
                    .containsEntry("status", "PENDING");

            // Idempotent retry while PENDING returns 200 and does NOT emit a second STOMP push.
            ResponseEntity<Map<String, Object>> duplicateRetry =
                    post(stranger, "/api/chat/requests", Map.of("recipientId", user, "note", "lần 1"));
            assertThat(duplicateRetry.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(data(duplicateRetry).get("id")).isEqualTo(firstId);
            assertThat(u.requests.poll(250, TimeUnit.MILLISECONDS)).isNull();

            // Reject -> no conversation created, DM remains forbidden.
            ResponseEntity<Map<String, Object>> rejected =
                    post(user, "/api/chat/requests/" + firstId + "/reject", Map.of());
            assertThat(data(rejected)).containsEntry("status", "REJECTED").containsEntry("conversationId", null);
            assertThat(post(stranger, "/api/chat/conversations", Map.of("participantIds", List.of(user))).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);

            // Retry after REJECTED -> creates a new PENDING request and Recipient accepts it.
            ResponseEntity<Map<String, Object>> retryAfterReject =
                    post(stranger, "/api/chat/requests", Map.of("recipientId", user, "note", "lần 2"));
            assertThat(retryAfterReject.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            String secondId = (String) data(retryAfterReject).get("id");
            assertThat(secondId).isNotEqualTo(firstId);
            assertThat(u.requests.poll(5, TimeUnit.SECONDS)).containsEntry("id", secondId);

            ResponseEntity<Map<String, Object>> accepted =
                    post(user, "/api/chat/requests/" + secondId + "/accept", Map.of());
            String convId = (String) data(accepted).get("conversationId");
            assertThat(s.requests.poll(5, TimeUnit.SECONDS))
                    .containsEntry("id", secondId)
                    .containsEntry("status", "ACCEPTED")
                    .containsEntry("conversationId", convId);

            s.send(convId, "xin chào sau khi accept", "m-after-accept");
            assertThat(u.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "xin chào sau khi accept");

            // 2. Block stops new STOMP messages and requests, but existing history stays readable (AT-36/37).
            when(relationships.get(stranger, user)).thenReturn(new UserRelationshipClient.Relationship(true, false));
            when(relationships.get(user, stranger)).thenReturn(new UserRelationshipClient.Relationship(true, false));

            s.send(convId, "tin sau khi bị block", "m-blocked");
            assertThat(s.errors.poll(5, TimeUnit.SECONDS))
                    .containsEntry("status", 403)
                    .containsEntry("code", "BLOCKED")
                    .containsEntry("clientMessageId", "m-blocked");
            assertThat(u.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();

            ResponseEntity<Map<String, Object>> reopenedForHistory =
                    post(user, "/api/chat/conversations", Map.of("participantIds", List.of(stranger)));
            assertThat(reopenedForHistory.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(data(reopenedForHistory)).containsEntry("id", convId);

            ResponseEntity<Map<String, Object>> history =
                    get(user, "/api/chat/conversations/" + convId + "/messages");
            assertThat(history.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(String.valueOf(history.getBody())).contains("xin chào sau khi accept");
        }
    }

    @Test
    void fanpageManagerHandoffAndOfficialRevocationProtectFormerManagerLeakAndCustomerSends() throws Exception {
        String reqId = (String) data(post(manager, "/api/chat/requests",
                Map.of("recipientId", user, "fanpageId", page))).get("id");

        // manager (M1) is removed; colleague (M2) remains manager; user (Bob) personally blocks M1.
        when(fanpages.chatAccess(page, manager)).thenReturn(new ChatFanpageClient.ChatAccess(true, false));
        when(fanpages.chatManagers(page)).thenReturn(List.of(colleague));
        when(relationships.get(manager, user)).thenReturn(new UserRelationshipClient.Relationship(true, false));
        when(relationships.get(user, manager)).thenReturn(new UserRelationshipClient.Relationship(true, false));

        // Former manager M1 cannot view or list the Fanpage request; current manager M2 can.
        assertThat(get(manager, "/api/chat/requests/" + reqId).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat((List<?>) dataList(get(manager, "/api/chat/requests/outgoing"))).isEmpty();
        assertThat(get(manager, "/api/chat/requests/outgoing?fanpageId=" + page).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Map<String, Object>> m2Get = get(colleague, "/api/chat/requests/" + reqId);
        assertThat(m2Get.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(data(m2Get)).containsEntry("id", reqId).containsEntry("senderId", null);
        assertThat(dataList(get(colleague, "/api/chat/requests/outgoing?fanpageId=" + page))).hasSize(1);

        try (Client m1 = connect(manager); Client m2 = connect(colleague); Client bob = connect(user)) {
            ResponseEntity<Map<String, Object>> accepted =
                    post(user, "/api/chat/requests/" + reqId + "/accept", Map.of());
            assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
            String convId = (String) data(accepted).get("conversationId");
            assertThat(convId).isEqualTo("dm-page:" + page + ":" + user);

            // Current manager M2 receives STOMP accept update; former manager M1 receives nothing.
            assertThat(m2.requests.poll(5, TimeUnit.SECONDS))
                    .containsEntry("id", reqId)
                    .containsEntry("status", "ACCEPTED")
                    .containsEntry("conversationId", convId)
                    .containsEntry("senderId", null);
            assertThat(m1.requests.poll(300, TimeUnit.MILLISECONDS)).isNull();

            // Customer can send while Fanpage is Official.
            bob.send(convId, "xin chào Fanpage", "bob-1");
            assertThat(m2.messages.poll(5, TimeUnit.SECONDS)).containsEntry("content", "xin chào Fanpage");

            // Fanpage loses Official status -> customer can still read history but STOMP send is refused.
            when(fanpages.chatAccess(page, user)).thenReturn(new ChatFanpageClient.ChatAccess(false, false));
            when(fanpages.chatAccess(page, colleague)).thenReturn(new ChatFanpageClient.ChatAccess(false, false));
            when(fanpages.chatManagers(page)).thenReturn(List.of());
            int savedBeforeRevoke = messageDb.size();

            bob.send(convId, "sau khi gỡ Official", "bob-after-revoke");
            assertThat(bob.errors.poll(5, TimeUnit.SECONDS))
                    .containsEntry("status", 403)
                    .containsEntry("code", "FANPAGE_CHAT_NOT_ALLOWED")
                    .containsEntry("clientMessageId", "bob-after-revoke");
            assertThat(messageDb).hasSize(savedBeforeRevoke);
            assertThat(get(user, "/api/chat/conversations/" + convId + "/messages").getStatusCode())
                    .isEqualTo(HttpStatus.OK);
        }
    }

    @Test
    void ac1_ac2_officialFanpageConversationHidesManagerAndRevokesRemovedManagerImmediately() throws Exception {
        String reqId = (String) data(post(manager, "/api/chat/requests",
                Map.of("recipientId", user, "fanpageId", page))).get("id");
        // Second manager retrying gets the same Fanpage request without learning colleague's personal id.
        ResponseEntity<Map<String, Object>> colleagueRetry =
                post(colleague, "/api/chat/requests", Map.of("recipientId", user, "fanpageId", page));
        assertThat(colleagueRetry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(data(colleagueRetry)).containsEntry("id", reqId).containsEntry("senderId", null);

        String convId = (String) data(post(user, "/api/chat/requests/" + reqId + "/accept", Map.of())).get("conversationId");
        assertThat(convId).isEqualTo("dm-page:" + page + ":" + user);

        try (Client m = connect(manager); Client c = connect(colleague); Client u = connect(user)) {
            m.send(convId, "Fanpage hỗ trợ bạn", "fp-1");
            Map<String, Object> toCustomer = u.messages.poll(5, TimeUnit.SECONDS);
            assertThat(toCustomer)
                    .containsEntry("content", "Fanpage hỗ trợ bạn")
                    .containsEntry("senderId", page)
                    .doesNotContainKey("actingUserId");
            assertThat(c.messages.poll(5, TimeUnit.SECONDS)).containsEntry("senderId", page);

            // Remove manager role -> immediately loses STOMP send, live delivery, and REST read access.
            when(fanpages.chatAccess(page, manager)).thenReturn(new ChatFanpageClient.ChatAccess(true, false));
            when(fanpages.chatManagers(page)).thenReturn(List.of(colleague));
            m.messages.clear();

            m.send(convId, "còn gửi được không?", "fp-revoked");
            assertThat(m.errors.poll(5, TimeUnit.SECONDS)).containsEntry("status", 403);
            assertThat(u.messages.poll(250, TimeUnit.MILLISECONDS)).isNull();
            assertThat(get(manager, "/api/chat/conversations/" + convId + "/messages").getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void ac3_handshakeWithoutUserIdAndUnauthorizedStompSubscriptionsAreRejected() throws Exception {
        // 1. Handshake without X-User-Id header is rejected at HTTP upgrade.
        WebSocketStompClient unauthStomp = new WebSocketStompClient(new StandardWebSocketClient());
        assertThatThrownBy(() -> unauthStomp.connectAsync(
                        "ws://localhost:" + port + "/ws/websocket",
                        new WebSocketHttpHeaders(),
                        new StompSessionHandlerAdapter() {})
                .get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
        unauthStomp.stop();

        // 2. Unauthorized STOMP subscription (/user/<other>/queue/... or /topic/...) triggers broker ERROR & disconnect.
        for (String forbiddenDest : List.of(
                "/user/" + friendB + "/queue/messages",
                "/user/" + friendB + "/queue/chat-requests",
                "/topic/messages")) {
            BlockingQueue<String> brokerErrors = new LinkedBlockingQueue<>();
            WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
            stomp.setMessageConverter(new MappingJackson2MessageConverter());
            WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
            handshake.add("X-User-Id", stranger);
            StompSession session = stomp.connectAsync(
                    "ws://localhost:" + port + "/ws/websocket",
                    handshake,
                    new StompSessionHandlerAdapter() {
                        @Override
                        public void handleFrame(StompHeaders headers, Object payload) {
                            brokerErrors.add(String.valueOf(headers.getFirst("message")));
                        }

                        @Override
                        public void handleTransportError(StompSession s, Throwable exception) {
                            brokerErrors.add(exception.getMessage() == null ? "transport-closed" : exception.getMessage());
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
                    // Expected: ChatStompInboundGuard rejects the frame and closes the STOMP session.
                }
                stomp.stop();
            }
        }
    }

    private ResponseEntity<Map<String, Object>> post(String userId, String path, Object body) {
        return rest.exchange(
                path,
                HttpMethod.POST,
                new HttpEntity<>(body, headers(userId)),
                new ParameterizedTypeReference<>() {});
    }

    private ResponseEntity<Map<String, Object>> get(String userId, String path) {
        return rest.exchange(
                path,
                HttpMethod.GET,
                new HttpEntity<>(headers(userId)),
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

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> dataList(ResponseEntity<Map<String, Object>> response) {
        assertThat(response.getBody()).as("body of %s", response.getStatusCode()).isNotNull();
        return (List<Map<String, Object>>) response.getBody().get("data");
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
