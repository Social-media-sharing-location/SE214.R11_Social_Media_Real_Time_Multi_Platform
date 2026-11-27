package com.socialapp.chat.security;

import com.socialapp.chat.client.ChatFanpageClient;
import com.socialapp.chat.client.UserRelationshipClient;
import com.socialapp.chat.controller.ChatStompController;
import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.dto.ChatSendError;
import com.socialapp.chat.dto.ChatSendRequest;
import com.socialapp.chat.repository.ChatRequestRepository;
import com.socialapp.chat.repository.ConversationRepository;
import com.socialapp.chat.repository.MessageRepository;
import com.socialapp.chat.service.DirectChatAccess;
import com.socialapp.common.exception.ForbiddenException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SE214-47 (Issue #87) Gate G4 WebSocket/STOMP security guard tests (AT-35, AT-36, AT-37):
 * - Handshake rejects missing/blank X-User-Id.
 * - Inbound STOMP guard rejects unauthenticated CONNECT, cross-user/topic subscribe,
 *   duplicate subscribe, unauthorized SEND destination, oversized frame, and rate/connection bursts.
 * - ChatStompController rejects stranger, blocked, and revoked Fanpage manager BEFORE saving or broadcasting,
 *   notifying the sender on /user/queue/errors with structured code & clientMessageId.
 */
class G4ChatWebSocketSecurityGuardTest {

    private UserHandshakeInterceptor handshakeInterceptor;
    private ChatStompInboundGuard guard;
    private ConversationRepository conversationRepository;
    private MessageRepository messageRepository;
    private SimpMessagingTemplate messagingTemplate;
    private UserRelationshipClient relationships;
    private ChatFanpageClient fanpages;
    private ChatRequestRepository requestRepository;
    private ChatStompController stompController;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        handshakeInterceptor = new UserHandshakeInterceptor();
        guard = new ChatStompInboundGuard();
        conversationRepository = mock(ConversationRepository.class);
        messageRepository = mock(MessageRepository.class);
        messagingTemplate = mock(SimpMessagingTemplate.class);
        relationships = mock(UserRelationshipClient.class);
        fanpages = mock(ChatFanpageClient.class);
        requestRepository = mock(ChatRequestRepository.class);
        KafkaTemplate<String, Object> kafkaTemplate = mock(KafkaTemplate.class);
        DirectChatAccess access = new DirectChatAccess(relationships, fanpages, requestRepository);
        stompController = new ChatStompController(
                conversationRepository, messageRepository, messagingTemplate, kafkaTemplate, access);
    }

    @Test
    void handshakeRejectsMissingOrBlankUserIdAndAcceptsGatewayStampedHeader() {
        var noHeaderReq = new MockHttpServletRequest();
        assertThat(handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(noHeaderReq),
                new ServletServerHttpResponse(new MockHttpServletResponse()),
                mock(WebSocketHandler.class),
                new HashMap<>())).isFalse();

        var blankHeaderReq = new MockHttpServletRequest();
        blankHeaderReq.addHeader("X-User-Id", "   ");
        assertThat(handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(blankHeaderReq),
                new ServletServerHttpResponse(new MockHttpServletResponse()),
                mock(WebSocketHandler.class),
                new HashMap<>())).isFalse();

        var validReq = new MockHttpServletRequest();
        validReq.addHeader("X-User-Id", "alice-g4");
        Map<String, Object> attrs = new HashMap<>();
        assertThat(handshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(validReq),
                new ServletServerHttpResponse(new MockHttpServletResponse()),
                mock(WebSocketHandler.class),
                attrs)).isTrue();
        assertThat(attrs).containsEntry("userId", "alice-g4");
    }

    @Test
    void inboundGuardBlocksUnauthorizedSubscriptionsOversizedFramesAndReleasesSlotsOnDisconnect() {
        ReflectionTestUtils.setField(guard, "maxConnectionsPerUser", 1);
        ReflectionTestUtils.setField(guard, "sendBurst", 2);
        ReflectionTestUtils.setField(guard, "sendPerSecond", 0.0);

        // Unauthenticated CONNECT rejected
        assertThatThrownBy(() -> guard.preSend(frame(StompCommand.CONNECT, "s0", null, null, null, new byte[0]), null))
                .isInstanceOf(MessageDeliveryException.class);

        // Connect session s1 for alice
        guard.preSend(frame(StompCommand.CONNECT, "s1", "alice", null, null, new byte[0]), null);
        // Second concurrent connection rejected while maxConnectionsPerUser=1
        assertThatThrownBy(() -> guard.preSend(frame(StompCommand.CONNECT, "s2", "alice", null, null, new byte[0]), null))
                .isInstanceOf(MessageDeliveryException.class);

        // Valid own-user subscriptions pass once; duplicate or cross-user/topic subscriptions fail
        guard.preSend(frame(StompCommand.SUBSCRIBE, "s1", "alice", "/user/queue/messages", "sub-m", new byte[0]), null);
        guard.preSend(frame(StompCommand.SUBSCRIBE, "s1", "alice", "/user/queue/errors", "sub-e", new byte[0]), null);
        guard.preSend(frame(StompCommand.SUBSCRIBE, "s1", "alice", "/user/queue/chat-requests", "sub-r", new byte[0]), null);

        for (String forbidden : List.of(
                "/user/queue/messages",
                "/user/bob/queue/messages",
                "/user/bob/queue/chat-requests",
                "/topic/messages",
                "/topic/private")) {
            assertThatThrownBy(() -> guard.preSend(
                    frame(StompCommand.SUBSCRIBE, "s1", "alice", forbidden, "sub-bad-" + forbidden.hashCode(), new byte[0]), null))
                    .isInstanceOf(MessageDeliveryException.class);
        }

        // Wrong SEND destination and oversized frame rejected
        assertThatThrownBy(() -> guard.preSend(
                frame(StompCommand.SEND, "s1", "alice", "/user/queue/messages", null, new byte[0]), null))
                .isInstanceOf(MessageDeliveryException.class);
        assertThatThrownBy(() -> guard.preSend(
                frame(StompCommand.SEND, "s1", "alice", "/app/chat.send", null, new byte[65_537]), null))
                .isInstanceOf(MessageDeliveryException.class);

        // Rate limit enforced after 2 sends
        guard.preSend(frame(StompCommand.SEND, "s1", "alice", "/app/chat.send", null, new byte[0]), null);
        guard.preSend(frame(StompCommand.SEND, "s1", "alice", "/app/chat.send", null, new byte[0]), null);
        assertThatThrownBy(() -> guard.preSend(
                frame(StompCommand.SEND, "s1", "alice", "/app/chat.send", null, new byte[0]), null))
                .isInstanceOf(MessageDeliveryException.class);

        // SessionDisconnectEvent releases connection slot so alice can reconnect cleanly
        guard.onSessionDisconnect(new SessionDisconnectEvent(
                this, MessageBuilder.withPayload(new byte[0]).build(), "s1", CloseStatus.NORMAL));
        assertThat(guard.preSend(frame(StompCommand.CONNECT, "s2", "alice", null, null, new byte[0]), null))
                .isNotNull();
    }

    @Test
    void stompControllerRefusesBlockedUserAndRevokedFanpageManagerBeforeSaveOrBroadcast() {
        // 1. Blocked personal conversation -> BLOCKED on /user/queue/errors, 0 save/broadcast
        Conversation dm = Conversation.builder()
                .id("conv-dm-1")
                .type(ConversationType.PRIVATE)
                .participantIds(List.of("alice", "bob"))
                .build();
        when(conversationRepository.findById("conv-dm-1")).thenReturn(Optional.of(dm));
        when(relationships.get("alice", "bob")).thenReturn(new UserRelationshipClient.Relationship(true, false));

        assertThatThrownBy(() -> stompController.sendMessage(
                new ChatSendRequest("conv-dm-1", "Blocked text", null, "cli-blk-1"),
                () -> "alice"))
                .isInstanceOf(ForbiddenException.class);

        verify(messageRepository, never()).save(any());
        ArgumentCaptor<ChatSendError> errorCaptor = ArgumentCaptor.forClass(ChatSendError.class);
        verify(messagingTemplate).convertAndSendToUser(eq("alice"), eq("/queue/errors"), errorCaptor.capture());
        assertThat(errorCaptor.getValue().code()).isEqualTo("BLOCKED");
        assertThat(errorCaptor.getValue().status()).isEqualTo(403);
        assertThat(errorCaptor.getValue().clientMessageId()).isEqualTo("cli-blk-1");

        // 2. Revoked Fanpage manager -> Forbidden on /user/queue/errors, 0 save/broadcast
        Conversation pageConv = Conversation.builder()
                .id("dm-page:fp-1:customer")
                .type(ConversationType.PRIVATE)
                .fanpageId("fp-1")
                .chatRequestId("req-fp-1")
                .participantIds(List.of("fp-1", "customer"))
                .build();
        when(conversationRepository.findById("dm-page:fp-1:customer")).thenReturn(Optional.of(pageConv));
        when(fanpages.chatAccess("fp-1", "ex-manager")).thenReturn(new ChatFanpageClient.ChatAccess(true, false));
        when(requestRepository.findById("req-fp-1")).thenReturn(Optional.of(ChatRequest.builder()
                .id("req-fp-1").fanpageId("fp-1").recipientId("customer").status(ChatRequestStatus.ACCEPTED).build()));

        assertThatThrownBy(() -> stompController.sendMessage(
                new ChatSendRequest("dm-page:fp-1:customer", "Former manager text", null, "cli-revoked-1"),
                () -> "ex-manager"))
                .isInstanceOf(ForbiddenException.class);

        verify(messageRepository, never()).save(any());
        verify(messagingTemplate, never()).convertAndSendToUser(eq("customer"), eq("/queue/messages"), any());
        ArgumentCaptor<ChatSendError> revokedError = ArgumentCaptor.forClass(ChatSendError.class);
        verify(messagingTemplate).convertAndSendToUser(eq("ex-manager"), eq("/queue/errors"), revokedError.capture());
        assertThat(revokedError.getValue().status()).isEqualTo(403);
        assertThat(revokedError.getValue().clientMessageId()).isEqualTo("cli-revoked-1");
    }

    private Message<byte[]> frame(StompCommand command, String sessionId, String userId,
                                  String destination, String subscriptionId, byte[] payload) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(sessionId);
        if (userId != null) {
            accessor.setUser((Principal) () -> userId);
        }
        accessor.setDestination(destination);
        accessor.setSubscriptionId(subscriptionId);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(payload, accessor.getMessageHeaders());
    }
}
