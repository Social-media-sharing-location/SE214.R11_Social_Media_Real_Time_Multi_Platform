package com.socialapp.chat.service;

import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.document.Message;
import com.socialapp.chat.dto.ConversationSummaryDto;
import com.socialapp.chat.repository.ConversationRepository;
import com.socialapp.chat.repository.MessageRepository;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.security.CurrentUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for ChatService — conversation creation/dedup, Fanpage inbox/recall,
 * membership-gated message history (preserved on Block) and read receipts.
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock
    private ConversationRepository conversationRepository;
    @Mock
    private MessageRepository messageRepository;
    @Mock
    private DirectChatAccess access;

    private StringRedisTemplate redisTemplate;
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        chatService = new ChatService(conversationRepository, messageRepository, redisTemplate, access);
        lenient().when(access.requireMember(any(), anyString())).thenAnswer(ChatServiceTest::participantOnly);
    }

    static Object participantOnly(InvocationOnMock call) {
        Conversation conversation = call.getArgument(0);
        String userId = call.getArgument(1);
        if (!conversation.getParticipantIds().contains(userId)) {
            throw new ForbiddenException("Not a participant of this conversation");
        }
        return userId;
    }

    @AfterEach
    void clearUser() {
        CurrentUserContext.clearForTests();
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
    void createPrivateConversationAcrossBlock_isRejectedButHistoryStaysReadable() {
        CurrentUserContext.setForTests("bob", List.of("USER"));
        doThrow(new ForbiddenException(DirectChatAccess.BLOCKED, "blocked"))
                .when(access).requireCanOpenPersonal(anyString(), anyString());

        assertThatThrownBy(() -> chatService.createConversation(List.of("alice"), null))
                .isInstanceOf(ForbiddenException.class);
        verify(conversationRepository, never()).save(any());
        verify(conversationRepository, never()).insert(any(Conversation.class));

        Conversation old = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(old));
        when(messageRepository.findByConversationIdOrderBySentAtDesc(eq("conv-1"), any())).thenReturn(Page.empty());
        assertThat(chatService.getMessages("conv-1", "bob", PageRequest.of(0, 20))).isNotNull();
        verify(messageRepository, never()).delete(any());
    }

    @Test
    void createConversation_existingPrivateConversation_returnsExistingWithoutInsertingAgain() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        Conversation existing = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findPrivateConversations(anyString(), anyString())).thenReturn(List.of(existing));

        Conversation result = chatService.createConversation(List.of("bob"), null);

        assertThat(result).isSameAs(existing);
        verify(conversationRepository, never()).save(any());
        verify(conversationRepository, never()).insert(any(Conversation.class));
    }

    @Test
    void createConversation_existingPrivateConversation_isStillReturnedForHistoryWhenBlockedOrUnfriended() {
        CurrentUserContext.setForTests("bob", List.of("USER"));
        Conversation existing = conversation("conv-history", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findPrivateConversations("bob", "alice")).thenReturn(List.of(existing));
        lenient().doThrow(new ForbiddenException(DirectChatAccess.BLOCKED, "blocked"))
                .when(access).requireCanOpenPersonal("bob", "alice");

        Conversation result = chatService.createConversation(List.of("alice"), null);

        assertThat(result).isSameAs(existing);
        verify(access, never()).requireCanOpenPersonal(anyString(), anyString());
        verify(conversationRepository, never()).insert(any(Conversation.class));
    }

    @Test
    void createConversation_legacyDuplicatePrivateConversations_reusesOldestInsteadOfFailing() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        Conversation older = conversation("conv-old", ConversationType.PRIVATE, List.of("alice", "bob"));
        older.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        Conversation newer = conversation("conv-new", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findPrivateConversations(anyString(), anyString()))
                .thenReturn(List.of(newer, older));

        assertThat(chatService.createConversation(List.of("bob"), null).getId()).isEqualTo("conv-old");
        verify(conversationRepository, never()).insert(any(Conversation.class));
    }

    @Test
    void createConversation_concurrentCreatorWins_returnsTheStoredConversation() {
        CurrentUserContext.setForTests("bob", List.of("USER"));
        Conversation winner = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findPrivateConversations(anyString(), anyString())).thenReturn(List.of());
        when(conversationRepository.insert(any(Conversation.class))).thenThrow(new DuplicateKeyException("dup"));
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(winner));

        assertThat(chatService.createConversation(List.of("alice"), null)).isSameAs(winner);
    }

    @Test
    void createConversation_noExistingPrivateConversation_createsNewDeterministicOne() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(conversationRepository.findPrivateConversations(anyString(), anyString())).thenReturn(List.of());
        when(conversationRepository.insert(any(Conversation.class))).thenAnswer(inv -> inv.getArgument(0));

        Conversation result = chatService.createConversation(List.of("bob"), null);

        assertThat(result.getType()).isEqualTo(ConversationType.PRIVATE);
        assertThat(result.getParticipantIds()).containsExactlyInAnyOrder("alice", "bob");
        assertThat(result.getId()).isEqualTo("dm:alice:bob");
        verify(access).requireCanOpenPersonal("alice", "bob");
        verify(conversationRepository).insert(any(Conversation.class));
    }

    @Test
    void createConversation_threeOrMoreDistinctParticipants_createsGroupConversationBetweenFriends() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(inv -> inv.getArgument(0));

        Conversation result = chatService.createConversation(List.of("bob", "carol"), "  Team  ");

        assertThat(result.getType()).isEqualTo(ConversationType.GROUP);
        assertThat(result.getParticipantIds()).containsExactlyInAnyOrder("alice", "bob", "carol");
        assertThat(result.getName()).isEqualTo("Team");
        assertThat(result.getOwnerId()).isEqualTo("alice");
        verify(conversationRepository, never()).findPrivateConversations(anyString(), anyString());
        verify(access).requireFriends("alice", "bob");
        verify(access).requireFriends("alice", "carol");
        verify(conversationRepository).save(any(Conversation.class));
    }

    @Test
    void openFanpage_bindsConversationToFanpageIdRatherThanManagerId() {
        when(conversationRepository.findById("dm-page:page-1:user-1")).thenReturn(Optional.empty());
        when(conversationRepository.insert(any(Conversation.class))).thenAnswer(inv -> inv.getArgument(0));

        Conversation conv = chatService.openFanpage("page-1", "user-1", "req-1");

        assertThat(conv.getId()).isEqualTo("dm-page:page-1:user-1");
        assertThat(conv.getFanpageId()).isEqualTo("page-1");
        assertThat(conv.getChatRequestId()).isEqualTo("req-1");
        assertThat(conv.getParticipantIds()).containsExactlyInAnyOrder("page-1", "user-1");
    }

    @Test
    void getConversations_sortsByLastMessageAtOrCreatedAtDescendingAndIncludesUnreadAndPreview() {
        Instant now = Instant.now();
        Conversation older = conversation("conv-old", ConversationType.PRIVATE, List.of("alice", "bob"));
        older.setCreatedAt(now.minusSeconds(100));
        older.setLastMessageAt(now.minusSeconds(50));
        older.setLastMessagePreview("Old msg");

        Conversation newer = conversation("conv-new", ConversationType.PRIVATE, List.of("alice", "carol"));
        newer.setCreatedAt(now.minusSeconds(200));
        newer.setLastMessageAt(now.minusSeconds(10));
        newer.setLastMessagePreview("New msg");

        Conversation noMessagesYet = conversation("conv-nomsg", ConversationType.PRIVATE, List.of("alice", "dave"));
        noMessagesYet.setCreatedAt(now);
        noMessagesYet.setLastMessageAt(null);

        when(conversationRepository.findByParticipantIdsContaining("alice"))
                .thenReturn(new ArrayList<>(List.of(older, newer, noMessagesYet)));
        when(messageRepository.countUnread("conv-nomsg", "alice")).thenReturn(0L);
        when(messageRepository.countUnread("conv-new", "alice")).thenReturn(3L);
        when(messageRepository.countUnread("conv-old", "alice")).thenReturn(1L);

        List<ConversationSummaryDto> result = chatService.getConversations("alice");

        assertThat(result).extracting(ConversationSummaryDto::id)
                .containsExactly("conv-nomsg", "conv-new", "conv-old");
        assertThat(result.get(1).unreadCount()).isEqualTo(3L);
        assertThat(result.get(1).lastMessagePreview()).isEqualTo("New msg");
        assertThat(result.get(1).lastMessageAt()).isEqualTo(now.minusSeconds(10));
        assertThat(result.get(2).unreadCount()).isEqualTo(1L);
    }

    @Test
    void getMessages_participant_returnsPage() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        Page<Message> page = new PageImpl<>(List.of(mock(Message.class)));
        Pageable pageable = PageRequest.of(0, 20);
        when(messageRepository.findByConversationIdOrderBySentAtDesc("conv-1", pageable)).thenReturn(page);

        Page<Message> result = chatService.getMessages("conv-1", "alice", pageable);

        assertThat(result).isSameAs(page);
    }

    @Test
    void getMessages_notParticipant_throwsForbidden() {
        Conversation conv = conversation("conv-1", ConversationType.PRIVATE, List.of("alice", "bob"));
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));
        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> chatService.getMessages("conv-1", "eve", pageable))
                .isInstanceOf(ForbiddenException.class);

        verify(messageRepository, never()).findByConversationIdOrderBySentAtDesc(anyString(), any());
    }

    @Test
    void markRead_fanpageManagerMarksAsFanpageIdentity() {
        Conversation conv = conversation("dm-page:page-1:bob", ConversationType.PRIVATE, List.of("page-1", "bob"));
        conv.setFanpageId("page-1");
        when(conversationRepository.findById("dm-page:page-1:bob")).thenReturn(Optional.of(conv));
        org.mockito.Mockito.doReturn("page-1").when(access).requireMember(conv, "manager-1");

        Message unread = Message.builder().id("m1").conversationId("dm-page:page-1:bob").readBy(new HashSet<>()).build();
        when(messageRepository.findByConversationId("dm-page:page-1:bob")).thenReturn(List.of(unread));

        chatService.markRead("dm-page:page-1:bob", "manager-1");

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository, times(1)).save(captor.capture());
        assertThat(unread.getReadBy()).containsExactly("page-1");
    }

    @Test
    void deleteMessage_bySenderOrCurrentFanpageManager_scrubsContentAndMarksDeleted() {
        Conversation conv = conversation("dm-page:page-1:bob", ConversationType.PRIVATE, List.of("page-1", "bob"));
        conv.setFanpageId("page-1");
        when(conversationRepository.findById("dm-page:page-1:bob")).thenReturn(Optional.of(conv));
        org.mockito.Mockito.doReturn("page-1").when(access).requireMember(conv, "colleague-manager");

        Message message = Message.builder()
                .id("m1")
                .conversationId("dm-page:page-1:bob")
                .senderId("page-1")
                .content("secret")
                .mediaUrl("http://media/1.png")
                .sentAt(Instant.now())
                .build();
        when(messageRepository.findById("m1")).thenReturn(Optional.of(message));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        Message result = chatService.deleteMessage("m1", "colleague-manager");

        assertThat(result.isDeleted()).isTrue();
        assertThat(result.getContent()).isNull();
        assertThat(result.getMediaUrl()).isNull();
    }

    @Test
    void deleteMessage_byNonSender_throwsForbiddenAndNeverSaves() {
        Message message = Message.builder()
                .id("m1")
                .conversationId("conv-1")
                .senderId("alice")
                .content("secret")
                .sentAt(Instant.now())
                .build();
        when(messageRepository.findById("m1")).thenReturn(Optional.of(message));

        assertThatThrownBy(() -> chatService.deleteMessage("m1", "bob"))
                .isInstanceOf(ForbiddenException.class);

        verify(messageRepository, never()).save(any());
    }

    @Test
    void onlineStatuses_mixedPresence_returnsPerUserMap() {
        when(redisTemplate.hasKey("presence:alice")).thenReturn(true);
        when(redisTemplate.hasKey("presence:bob")).thenReturn(false);

        var result = chatService.onlineStatuses(List.of("alice", "bob"));

        assertThat(result).containsEntry("alice", true).containsEntry("bob", false);
    }

    @Test
    void getConversationOrThrow_missing_throwsResourceNotFound() {
        when(conversationRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> chatService.getConversationOrThrow("missing"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void createConversation_selfOnlyOrEmpty_throwsBadRequestInsteadOfSingleMemberGroup() {
        CurrentUserContext.setForTests("alice", List.of("USER"));

        assertThatThrownBy(() -> chatService.createConversation(List.of(), null))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> chatService.createConversation(List.of("alice"), null))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> chatService.createConversation(List.of("   ", "alice"), null))
                .isInstanceOf(BadRequestException.class);
        verify(conversationRepository, never()).save(any());
    }

    @Test
    void canViewMedia_allowsParticipantAndActiveFanpageManager_deniesStrangerPrefixAndDeleted() {
        Conversation personal = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        Conversation fpConv = conversation("dm-page:page-1:cust", ConversationType.PRIVATE, List.of("page-1", "cust"));
        fpConv.setFanpageId("page-1");

        Message imgMsg = Message.builder()
                .id("m1").conversationId("dm:alice:bob").senderId("alice")
                .mediaUrl("/api/media/med-1/content/media.jpg").deleted(false).build();
        Message prefixCollisionMsg = Message.builder()
                .id("m2").conversationId("dm:carol:dave").senderId("carol")
                .mediaUrl("/api/media/med-10/content/media.jpg").deleted(false).build();
        Message fpMsg = Message.builder()
                .id("m3").conversationId("dm-page:page-1:cust").senderId("cust")
                .mediaUrl("/api/media/med-fp/content/media.png").deleted(false).build();

        when(messageRepository.findActiveByMediaUrlRegex("med-1")).thenReturn(List.of(imgMsg, prefixCollisionMsg));
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(personal));
        when(messageRepository.findActiveByMediaUrlRegex("med-fp")).thenReturn(List.of(fpMsg));
        when(conversationRepository.findById("dm-page:page-1:cust")).thenReturn(Optional.of(fpConv));
        org.mockito.Mockito.doReturn("page-1").when(access).requireMember(fpConv, "mgr-active");

        assertThat(chatService.canViewMedia("med-1", "bob")).isTrue();
        assertThat(chatService.canViewMedia("med-1", "carol")).isFalse();
        assertThat(chatService.canViewMedia("med-1", "eve")).isFalse();
        assertThat(chatService.canViewMedia("med-fp", "mgr-active")).isTrue();
        assertThat(chatService.canViewMedia("med-fp", "mgr-revoked")).isFalse();
        assertThat(ChatService.referencesMediaId("/api/media/med-10/content/media.jpg", "med-1")).isFalse();
        assertThat(ChatService.referencesMediaId("/api/media/med-1/content/media.jpg", "med-1")).isTrue();
    }

    @Test
    void presence_hidesOnlineStatusWhenBlockedAndCapsBatchAt100() {
        when(redisTemplate.hasKey("presence:bob")).thenReturn(true);
        when(redisTemplate.hasKey("presence:carol")).thenReturn(true);
        when(access.isBlockedOrUnavailable("alice", "bob")).thenReturn(true);
        when(access.isBlockedOrUnavailable("alice", "carol")).thenReturn(false);

        assertThat(chatService.isOnline("alice", "bob")).isFalse();
        assertThat(chatService.isOnline("alice", "carol")).isTrue();
        assertThat(chatService.onlineStatuses("alice", List.of("bob", "carol")))
                .containsEntry("bob", false)
                .containsEntry("carol", true);

        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tooMany.add("user-" + i);
        }
        assertThatThrownBy(() -> chatService.onlineStatuses("alice", tooMany))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void markRead_whenReadReceiptsDisabled_doesNotPopulatePublicReadByButUpdatesLocalWatermark() {
        Conversation conv = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        conv.setLastMessageAt(Instant.parse("2026-12-01T10:00:00Z"));
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(conv));
        when(access.isReadReceiptsEnabled("alice")).thenReturn(false);

        chatService.markRead("dm:alice:bob", "alice");

        verify(messageRepository, never()).findByConversationId(anyString());
        verify(messageRepository, never()).save(any(Message.class));
        verify(conversationRepository).updateLastReadAt(eq("dm:alice:bob"), eq("alice"), any(Instant.class));
        verify(conversationRepository, never()).save(any());
    }

    @Test
    void deleteMessage_recallingLatestMessage_scrubsConversationLastMessagePreview() {
        Instant sentAt = Instant.parse("2026-12-01T10:00:00Z");
        Conversation conv = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        conv.setLastMessagePreview("Top secret");
        conv.setLastMessageAt(sentAt);

        Message msg = Message.builder()
                .id("m-last").conversationId("dm:alice:bob").senderId("alice")
                .content("Top secret").sentAt(sentAt).build();
        when(messageRepository.findById("m-last")).thenReturn(Optional.of(msg));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(conv));
        when(messageRepository.findTopByConversationIdOrderBySentAtDesc("dm:alice:bob")).thenReturn(Optional.of(msg));

        chatService.deleteMessage("m-last", "alice");

        verify(conversationRepository).updateLastMessagePreview("dm:alice:bob", ChatService.RECALLED_MESSAGE_PREVIEW);
        verify(conversationRepository, never()).save(any());
    }

    @Test
    void deleteMessage_recallingOlderMessage_preservesLatestPreview() {
        Conversation conv = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        conv.setLastMessagePreview("Latest visible");
        conv.setLastMessageAt(Instant.parse("2026-12-01T10:05:00Z"));

        Message older = Message.builder()
                .id("m-old").conversationId("dm:alice:bob").senderId("alice")
                .content("Old secret").sentAt(Instant.parse("2026-12-01T10:00:00Z")).build();
        Message newer = Message.builder()
                .id("m-new").conversationId("dm:alice:bob").senderId("bob")
                .content("Latest visible").sentAt(Instant.parse("2026-12-01T10:05:00Z")).build();

        when(messageRepository.findById("m-old")).thenReturn(Optional.of(older));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(conv));
        when(messageRepository.findTopByConversationIdOrderBySentAtDesc("dm:alice:bob")).thenReturn(Optional.of(newer));

        chatService.deleteMessage("m-old", "alice");

        assertThat(conv.getLastMessagePreview()).isEqualTo("Latest visible");
        verify(conversationRepository, never()).save(conv);
    }

    @Test
    void markRead_whenReadReceiptsEnabled_pushesStompReadReceiptToPeer() {
        org.springframework.messaging.simp.SimpMessagingTemplate stomp =
                org.mockito.Mockito.mock(org.springframework.messaging.simp.SimpMessagingTemplate.class);
        ChatService serviceWithStomp = new ChatService(conversationRepository, messageRepository, redisTemplate, access, stomp);
        Conversation conv = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        Message unread = Message.builder()
                .id("m-1").conversationId("dm:alice:bob").senderId("bob")
                .content("hello").sentAt(Instant.now()).build();
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(conv));
        when(access.isReadReceiptsEnabled("alice")).thenReturn(true);
        when(access.deliveryTargets(conv)).thenReturn(List.of("alice", "bob"));
        when(messageRepository.findByConversationId("dm:alice:bob")).thenReturn(List.of(unread));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        serviceWithStomp.markRead("dm:alice:bob", "alice");

        verify(stomp).convertAndSendToUser(
                eq("bob"),
                eq(ChatService.READ_RECEIPTS_DESTINATION),
                any(com.socialapp.chat.dto.ChatReadReceiptEvent.class));
        verify(stomp, never()).convertAndSendToUser(eq("alice"), anyString(), any());
    }

    @Test
    void markRead_whenStompBroadcastThrows_stillSucceedsWithout500() {
        org.springframework.messaging.simp.SimpMessagingTemplate stomp =
                org.mockito.Mockito.mock(org.springframework.messaging.simp.SimpMessagingTemplate.class);
        org.mockito.Mockito.doThrow(new RuntimeException("broker down"))
                .when(stomp).convertAndSendToUser(anyString(), anyString(), any());
        ChatService serviceWithStomp = new ChatService(conversationRepository, messageRepository, redisTemplate, access, stomp);
        Conversation conv = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        Message unread = Message.builder()
                .id("m-2").conversationId("dm:alice:bob").senderId("bob")
                .content("hello").sentAt(Instant.now()).build();
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(conv));
        when(access.isReadReceiptsEnabled("alice")).thenReturn(true);
        when(access.deliveryTargets(conv)).thenReturn(List.of("alice", "bob"));
        when(messageRepository.findByConversationId("dm:alice:bob")).thenReturn(List.of(unread));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        serviceWithStomp.markRead("dm:alice:bob", "alice");

        verify(messageRepository).save(unread);
        verify(conversationRepository).updateLastReadAt(eq("dm:alice:bob"), eq("alice"), any(Instant.class));
        assertThat(unread.getReadBy()).contains("alice");
    }

    @Test
    void markRead_skipsOwnAndDeletedMessages() {
        org.springframework.messaging.simp.SimpMessagingTemplate stomp =
                org.mockito.Mockito.mock(org.springframework.messaging.simp.SimpMessagingTemplate.class);
        ChatService serviceWithStomp = new ChatService(conversationRepository, messageRepository, redisTemplate, access, stomp);
        Conversation conv = conversation("dm:alice:bob", ConversationType.PRIVATE, List.of("alice", "bob"));
        Message ownMsg = Message.builder()
                .id("m-own").conversationId("dm:alice:bob").senderId("alice")
                .content("mine").sentAt(Instant.now()).build();
        Message deletedMsg = Message.builder()
                .id("m-del").conversationId("dm:alice:bob").senderId("bob")
                .deleted(true).content("recalled").sentAt(Instant.now()).build();
        when(conversationRepository.findById("dm:alice:bob")).thenReturn(Optional.of(conv));
        when(access.isReadReceiptsEnabled("alice")).thenReturn(true);
        when(messageRepository.findByConversationId("dm:alice:bob")).thenReturn(List.of(ownMsg, deletedMsg));

        serviceWithStomp.markRead("dm:alice:bob", "alice");

        verify(messageRepository, never()).save(any(Message.class));
        verify(stomp, never()).convertAndSendToUser(anyString(), anyString(), any());
        assertThat(ownMsg.getReadBy()).isEmpty();
        assertThat(deletedMsg.getReadBy()).isEmpty();
    }

    // ---------- SE214-155 group chat ----------

    private static List<String> otherMembers(int count) {
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ids.add("user-" + i);
        }
        return ids;
    }

    private void assertGroupRejected(List<String> participantIds, String name) {
        assertThatThrownBy(() -> chatService.createConversation(participantIds, name))
                .isInstanceOf(BadRequestException.class);
        verify(conversationRepository, never()).save(any());
    }

    @Test
    void createGroup_invalidNameOrMemberCount_isRejectedWithoutSaving() {
        CurrentUserContext.setForTests("alice", List.of("USER"));

        assertGroupRejected(List.of("bob", "carol"), null);
        assertGroupRejected(List.of("bob", "carol"), "   ");
        assertGroupRejected(List.of("bob", "carol"), "x".repeat(101));
        assertGroupRejected(List.of("bob", "bob", "alice"), "Team");
        assertGroupRejected(otherMembers(100), "Team");
    }

    @Test
    void createGroup_atTheNameAndMemberLimits_isAllowed() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(inv -> inv.getArgument(0));

        Conversation result = chatService.createConversation(otherMembers(99), "x".repeat(100));

        assertThat(result.getParticipantIds()).hasSize(100);
    }

    @Test
    void createGroup_withNonFriend_isForbiddenAndNotSaved() {
        CurrentUserContext.setForTests("alice", List.of("USER"));
        lenient().doThrow(new ForbiddenException("not friends")).when(access).requireFriends("alice", "carol");

        assertThatThrownBy(() -> chatService.createConversation(List.of("bob", "carol"), "Team"))
                .isInstanceOf(ForbiddenException.class);
        verify(conversationRepository, never()).save(any());
    }

    private Conversation group(String ownerId, String... members) {
        Conversation group = conversation("g1", ConversationType.GROUP, List.of(members));
        group.setOwnerId(ownerId);
        return group;
    }

    @Test
    void leaveGroup_nonOwner_keepsTheOwner() {
        when(conversationRepository.findById("g1")).thenReturn(Optional.of(group("alice", "alice", "bob", "carol")));
        when(conversationRepository.removeGroupMember("g1", "bob"))
                .thenReturn(Optional.of(group("alice", "alice", "carol")));

        chatService.leaveGroup("g1", "bob");

        verify(conversationRepository, never()).transferGroupOwner(any(), any(), any());
        verify(conversationRepository, never()).deleteGroupIfEmpty(any());
        verify(conversationRepository, never()).save(any());
    }

    @Test
    void leaveGroup_owner_retriesWithFreshStateWhenTheChosenSuccessorLeftMeanwhile() {
        when(conversationRepository.findById("g1")).thenReturn(
                Optional.of(group("alice", "alice", "bob", "carol")), Optional.of(group("alice", "carol")));
        when(conversationRepository.removeGroupMember("g1", "alice"))
                .thenReturn(Optional.of(group("alice", "bob")));
        when(conversationRepository.transferGroupOwner("g1", "alice", "bob")).thenReturn(false);
        when(conversationRepository.transferGroupOwner("g1", "alice", "carol")).thenReturn(true);

        chatService.leaveGroup("g1", "alice");

        verify(conversationRepository).transferGroupOwner("g1", "alice", "carol");
    }

    @Test
    void leaveGroup_lastMember_removesTheEmptyGroup() {
        when(conversationRepository.findById("g1")).thenReturn(Optional.of(group("alice", "alice")));
        when(conversationRepository.removeGroupMember("g1", "alice")).thenReturn(Optional.of(group("alice")));

        chatService.leaveGroup("g1", "alice");

        verify(conversationRepository).deleteGroupIfEmpty("g1");
    }

    @Test
    void leaveGroup_outsiderOrPrivateConversation_isRejected() {
        when(conversationRepository.findById("g1")).thenReturn(Optional.of(group("alice", "alice", "bob", "carol")));
        when(conversationRepository.removeGroupMember("g1", "eve")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> chatService.leaveGroup("g1", "eve")).isInstanceOf(ForbiddenException.class);

        when(conversationRepository.findById("p1"))
                .thenReturn(Optional.of(conversation("p1", ConversationType.PRIVATE, List.of("alice", "bob"))));
        assertThatThrownBy(() -> chatService.leaveGroup("p1", "alice")).isInstanceOf(BadRequestException.class);
        verify(conversationRepository, never()).removeGroupMember("p1", "alice");
    }
}
