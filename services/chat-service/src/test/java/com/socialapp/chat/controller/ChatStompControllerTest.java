package com.socialapp.chat.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.document.Message;
import com.socialapp.chat.dto.ChatSendError;
import com.socialapp.chat.dto.ChatSendRequest;
import com.socialapp.chat.repository.ConversationRepository;
import com.socialapp.chat.repository.MessageRepository;
import com.socialapp.chat.security.StompPrincipal;
import com.socialapp.chat.service.DirectChatAccess;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.MessageEvent;
import com.socialapp.common.exception.ForbiddenException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for STOMP message-send enforcement, error feedback, and Fanpage manager isolation (SE214-44). */
@ExtendWith(MockitoExtension.class)
class ChatStompControllerTest {

    @Mock
    private ConversationRepository conversationRepository;
    @Mock
    private MessageRepository messageRepository;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private DirectChatAccess access;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private ChatStompController controller;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        controller = new ChatStompController(
                conversationRepository, messageRepository, messagingTemplate, kafkaTemplate, access);
        lenient().when(access.requireCanSend(any(), anyString())).thenAnswer(ChatStompControllerTest::participantOnly);
        lenient().when(access.deliveryTargets(any()))
                .thenAnswer(call -> ((Conversation) call.getArgument(0)).getParticipantIds());
    }

    static Object participantOnly(InvocationOnMock call) {
        Conversation conversation = call.getArgument(0);
        String userId = call.getArgument(1);
        if (!conversation.getParticipantIds().contains(userId)) {
            throw new ForbiddenException("Not a participant of this conversation");
        }
        return userId;
    }

    private Conversation conversation(String id, ConversationType type, List<String> participantIds) {
        return Conversation.builder()
                .id(id)
                .type(type)
                .participantIds(new ArrayList<>(participantIds))
                .createdAt(Instant.now())
                .build();
    }

    @Test
    void sendOnExistingPrivateConversationAfterBlock_storesAndBroadcastsNothing() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        doThrow(new ForbiddenException(DirectChatAccess.BLOCKED, "blocked"))
                .when(access).requireCanSend(conv, "bob");

        assertThatCode(() -> controller.sendMessage(
                new ChatSendRequest("conv-1", "still there?", null), new StompPrincipal("bob")))
                .doesNotThrowAnyException();

        ArgumentCaptor<Object> error = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("bob"), eq(ChatStompController.ERRORS_DESTINATION), error.capture());
        assertThat(error.getValue()).isEqualTo(new ChatSendError("conv-1", null, 403, DirectChatAccess.BLOCKED, "blocked"));
        verify(messageRepository, never()).save(any());
        verify(conversationRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
        verify(messagingTemplate, never()).convertAndSendToUser(anyString(), eq("/queue/messages"), any());
        assertThat(conv.getParticipantIds()).containsExactly("alice", "bob");
    }

    @Test
    void messageBeforeRequestIsAccepted_isRefusedWithReasonOnSenderErrorQueueOnly() {
        Conversation conv = conversation("conv-legacy", ConversationType.PRIVATE, List.of("stranger", "bob"));
        when(conversationRepository.findById("conv-legacy")).thenReturn(Optional.of(conv));
        doThrow(new ForbiddenException(DirectChatAccess.CHAT_REQUEST_REQUIRED, "A chat request must be accepted before messaging this user"))
                .when(access).requireCanSend(conv, "stranger");

        assertThatCode(() -> controller.sendMessage(
                new ChatSendRequest("conv-legacy", "hi", null, "draft-7"), new StompPrincipal("stranger")))
                .doesNotThrowAnyException();

        ArgumentCaptor<Object> error = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("stranger"), eq(ChatStompController.ERRORS_DESTINATION), error.capture());
        assertThat(error.getValue()).isEqualTo(new ChatSendError(
                "conv-legacy",
                "draft-7",
                403,
                DirectChatAccess.CHAT_REQUEST_REQUIRED,
                "A chat request must be accepted before messaging this user"));
        verify(messagingTemplate, never()).convertAndSendToUser(eq("bob"), anyString(), any());
        verify(messageRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
    }

    @Test
    void sendMessage_notAParticipant_sendsForbiddenErrorWithoutClosingSessionOrPersisting() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        ChatSendRequest request = new ChatSendRequest("conv-1", "hi", null);

        assertThatCode(() -> controller.sendMessage(request, new StompPrincipal("eve")))
                .doesNotThrowAnyException();

        ArgumentCaptor<Object> error = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("eve"), eq(ChatStompController.ERRORS_DESTINATION), error.capture());
        assertThat(((ChatSendError) error.getValue()).status()).isEqualTo(403);
        verify(messageRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
        verify(messagingTemplate, never()).convertAndSendToUser(anyString(), eq("/queue/messages"), any());
    }

    @Test
    void sendMessage_conversationNotFound_sendsNotFoundErrorWithoutClosingSession() {
        when(conversationRepository.findById("missing")).thenReturn(Optional.empty());
        ChatSendRequest request = new ChatSendRequest("missing", "hi", null);

        assertThatCode(() -> controller.sendMessage(request, new StompPrincipal("alice")))
                .doesNotThrowAnyException();

        ArgumentCaptor<Object> error = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("alice"), eq(ChatStompController.ERRORS_DESTINATION), error.capture());
        assertThat(((ChatSendError) error.getValue()).status()).isEqualTo(404);
    }

    @Test
    void sendMessage_privateConversation_savesUpdatesConversationPublishesToOtherParticipantAndBroadcastsToBoth() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));
        ChatSendRequest request = new ChatSendRequest("conv-1", "hello bob", null);

        controller.sendMessage(request, new StompPrincipal("alice"));

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository).save(messageCaptor.capture());
        assertThat(messageCaptor.getValue().getSenderId()).isEqualTo("alice");
        assertThat(messageCaptor.getValue().getContent()).isEqualTo("hello bob");
        assertThat(messageCaptor.getValue().getConversationId()).isEqualTo("conv-1");

        ArgumentCaptor<MessageEvent> eventCaptor = ArgumentCaptor.forClass(MessageEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.MESSAGE), eq("conv-1"), eventCaptor.capture());
        assertThat(eventCaptor.getValue().senderId()).isEqualTo("alice");
        assertThat(eventCaptor.getValue().recipientId()).isEqualTo("bob");

        verify(messagingTemplate, times(1)).convertAndSendToUser(eq("alice"), eq("/queue/messages"), any(Message.class));
        verify(messagingTemplate, times(1)).convertAndSendToUser(eq("bob"), eq("/queue/messages"), any(Message.class));
    }

    @Test
    void managerWritesAsFanpageAndOnlyCurrentManagersReceiveReplies() throws Exception {
        Conversation conv = conversation("dm-page:page:u", ConversationType.PRIVATE, List.of("page", "u"));
        conv.setFanpageId("page");
        when(conversationRepository.findById("dm-page:page:u")).thenReturn(Optional.of(conv));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));
        doReturn("page").when(access).requireCanSend(conv, "m");
        doReturn(List.of("u", "colleague")).when(access).deliveryTargets(conv);

        controller.sendMessage(new ChatSendRequest("dm-page:page:u", "xin chào", null), new StompPrincipal("m"));

        ArgumentCaptor<Message> saved = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository).save(saved.capture());
        assertThat(saved.getValue().getSenderId()).isEqualTo("page");
        assertThat(saved.getValue().getActingUserId()).isEqualTo("m");
        // Client JSON never carries the manager's personal account id.
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(saved.getValue());
        assertThat(json).doesNotContain("\"m\"").doesNotContain("actingUserId");

        ArgumentCaptor<MessageEvent> event = ArgumentCaptor.forClass(MessageEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.MESSAGE), eq("dm-page:page:u"), event.capture());
        assertThat(event.getValue().senderId()).isEqualTo("page");
        assertThat(event.getValue().recipientId()).isEqualTo("u");
        verify(messagingTemplate).convertAndSendToUser(eq("u"), eq("/queue/messages"), any(Message.class));
        verify(messagingTemplate).convertAndSendToUser(eq("colleague"), eq("/queue/messages"), any(Message.class));
        verify(messagingTemplate, never()).convertAndSendToUser(eq("m"), eq("/queue/messages"), any());
        verify(messagingTemplate, never()).convertAndSendToUser(eq("page"), anyString(), any());

        // C-05: customer's reply notifies current Official Fanpage managers (colleague) and never a removed manager (m).
        clearInvocations(kafkaTemplate, messagingTemplate);
        doReturn(List.of("colleague", "m2")).when(access).fanpageManagers("page");
        controller.sendMessage(new ChatSendRequest("dm-page:page:u", "cảm ơn", null), new StompPrincipal("u"));
        ArgumentCaptor<MessageEvent> managerEvents = ArgumentCaptor.forClass(MessageEvent.class);
        verify(kafkaTemplate, times(2)).send(eq(KafkaTopics.MESSAGE), eq("dm-page:page:u"), managerEvents.capture());
        assertThat(managerEvents.getAllValues()).extracting(MessageEvent::senderId).containsOnly("u");
        assertThat(managerEvents.getAllValues()).extracting(MessageEvent::recipientId)
                .containsExactlyInAnyOrder("colleague", "m2");
        verify(messagingTemplate, never()).convertAndSendToUser(eq("m"), anyString(), any());
    }

    @Test
    void sendMessage_groupConversation_recipientIdIsNullAndBroadcastsToAllParticipants() {
        Conversation conv = conversation("conv-2", ConversationType.GROUP, List.of("alice", "bob", "carol"));
        when(conversationRepository.findById("conv-2")).thenReturn(Optional.of(conv));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));
        ChatSendRequest request = new ChatSendRequest("conv-2", "hey everyone", null);

        controller.sendMessage(request, new StompPrincipal("alice"));

        ArgumentCaptor<MessageEvent> eventCaptor = ArgumentCaptor.forClass(MessageEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.MESSAGE), eq("conv-2"), eventCaptor.capture());
        assertThat(eventCaptor.getValue().recipientId()).isNull();

        verify(messagingTemplate, times(1)).convertAndSendToUser(eq("alice"), eq("/queue/messages"), any(Message.class));
        verify(messagingTemplate, times(1)).convertAndSendToUser(eq("bob"), eq("/queue/messages"), any(Message.class));
        verify(messagingTemplate, times(1)).convertAndSendToUser(eq("carol"), eq("/queue/messages"), any(Message.class));
    }

    @Test
    void sendMessage_contentLongerThan100Chars_previewIsTruncated() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));
        String longContent = "x".repeat(150);
        ChatSendRequest request = new ChatSendRequest("conv-1", longContent, null);

        controller.sendMessage(request, new StompPrincipal("alice"));

        verify(conversationRepository).updateLastMessage(eq("conv-1"), eq("x".repeat(100)), any());
        // SE214-155: a full save would restore members who left after this conversation was read.
        verify(conversationRepository, never()).save(any());
    }
}
