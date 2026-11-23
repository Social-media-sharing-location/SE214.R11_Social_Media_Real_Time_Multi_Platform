package com.socialapp.chat.service;

import com.socialapp.chat.client.UserRelationshipClient;
import com.socialapp.chat.controller.ChatStompController;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.dto.ChatSendRequest;
import com.socialapp.chat.repository.ConversationRepository;
import com.socialapp.chat.repository.MessageRepository;
import com.socialapp.chat.security.StompPrincipal;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.security.CurrentUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SE214-64: a block in either direction (as reported by user-service) refuses
 * new chat interactions — creating a conversation over REST and sending a
 * message over STOMP — while existing conversations and messages are kept.
 */
@ExtendWith(MockitoExtension.class)
class ChatBlockEnforcementTest {

    @Mock
    private ConversationRepository conversationRepository;
    @Mock
    private MessageRepository messageRepository;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private UserRelationshipClient relationships;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private ChatService chatService;
    private ChatStompController stompController;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        ChatBlockGuard guard = new ChatBlockGuard(relationships);
        chatService = new ChatService(conversationRepository, messageRepository, mock(StringRedisTemplate.class), guard);
        stompController = new ChatStompController(conversationRepository, messageRepository, messagingTemplate,
                kafkaTemplate, guard);
    }

    @AfterEach
    void clearUser() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void createConversation_withBlockedUser_isForbiddenAndNotSaved() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(conversationRepository.findPrivateConversation(anyString(), anyString())).thenReturn(Optional.empty());
        when(relationships.get("bob", "alice")).thenReturn(new UserRelationshipClient.Relationship(true, false));

        assertThatThrownBy(() -> chatService.createConversation(List.of("bob")))
                .isInstanceOf(ForbiddenException.class);

        verify(conversationRepository, never()).save(any());
    }

    @Test
    void createConversation_existingPrivateConversation_isStillReturnedForHistory() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        Conversation existing = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findPrivateConversation(anyString(), anyString())).thenReturn(Optional.of(existing));

        assertThat(chatService.createConversation(List.of("bob"))).isSameAs(existing);
        verifyNoInteractions(relationships);
    }

    @Test
    void createGroupConversation_includingBlockedUser_isForbidden() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(relationships.get("bob", "alice")).thenReturn(new UserRelationshipClient.Relationship(false, true));
        when(relationships.get("carol", "alice")).thenReturn(new UserRelationshipClient.Relationship(true, false));

        assertThatThrownBy(() -> chatService.createConversation(List.of("bob", "carol")))
                .isInstanceOf(ForbiddenException.class);

        verify(conversationRepository, never()).save(any());
    }

    @Test
    void createConversation_whenUserServiceIsDown_failsClosedWith503() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(conversationRepository.findPrivateConversation(anyString(), anyString())).thenReturn(Optional.empty());
        when(relationships.get("bob", "alice")).thenThrow(new RuntimeException("connection refused"));

        assertThatThrownBy(() -> chatService.createConversation(List.of("bob")))
                .isInstanceOf(ServiceUnavailableException.class);

        verify(conversationRepository, never()).save(any());
    }

    @Test
    void createConversation_withoutBlock_isSaved() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(conversationRepository.findPrivateConversation(anyString(), anyString())).thenReturn(Optional.empty());
        when(relationships.get("bob", "alice")).thenReturn(new UserRelationshipClient.Relationship(false, false));
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(inv -> inv.getArgument(0));

        Conversation created = chatService.createConversation(List.of("bob"));

        assertThat(created.getParticipantIds()).containsExactlyInAnyOrder("alice", "bob");
    }

    @Test
    void sendMessage_inPrivateConversationAfterBlock_isForbiddenAndNothingIsPersistedOrPushed() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        when(relationships.get("bob", "alice")).thenReturn(new UserRelationshipClient.Relationship(true, false));

        assertThatThrownBy(() -> stompController.sendMessage(
                new ChatSendRequest("conv-1", "hi", null), new StompPrincipal("alice")))
                .isInstanceOf(ForbiddenException.class);

        verify(messageRepository, never()).save(any());
        verify(messageRepository, never()).delete(any());
        verify(conversationRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    void sendMessage_inPrivateConversationWithoutBlock_isDelivered() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        when(relationships.get("bob", "alice")).thenReturn(new UserRelationshipClient.Relationship(false, false));
        when(messageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        stompController.sendMessage(new ChatSendRequest("conv-1", "hi", null), new StompPrincipal("alice"));

        verify(messageRepository).save(any());
    }

    private Conversation conversation(String id, ConversationType type, List<String> participantIds) {
        return Conversation.builder()
                .id(id)
                .type(type)
                .participantIds(new ArrayList<>(participantIds))
                .createdAt(Instant.now())
                .build();
    }
}
