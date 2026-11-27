package com.socialapp.chat.service;

import com.socialapp.chat.client.UserRelationshipClient.Relationship;
import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.repository.ChatRequestRepository;
import com.socialapp.chat.repository.ChatRequestStore;
import com.socialapp.common.event.ChatRequestEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.ApiException;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SE214-44: request lifecycle, retries, crossing requests, repeated/conflicting decisions, and Fanpage senders. */
class ChatRequestServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-26T08:00:00Z");

    private final ChatRequestRepository requests = mock(ChatRequestRepository.class);
    private final ChatRequestStore store = mock(ChatRequestStore.class);
    private final DirectChatAccess access = mock(DirectChatAccess.class);
    private final ChatService chatService = mock(ChatService.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private ChatRequestService service;

    @BeforeEach
    void setUp() {
        service = new ChatRequestService(
                requests, store, access, chatService, kafka, messaging, Clock.fixed(NOW, ZoneOffset.UTC));
        when(access.requireNotBlocked(anyString(), anyString())).thenReturn(new Relationship(false, false));
        when(requests.findFirstBySenderKeyAndRecipientIdAndStatus(anyString(), anyString(), any()))
                .thenReturn(Optional.empty());
        when(requests.insert(any(ChatRequest.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void ac1_strangerRequestIsStoredPendingAnnouncedAndPushedToRecipient() {
        var result = service.send("s", "u", null, "xin chào");

        assertThat(result.created()).isTrue();
        assertThat(result.request().status()).isEqualTo(ChatRequestStatus.PENDING);
        assertThat(result.request().note()).isEqualTo("xin chào");
        assertThat(result.request().conversationId()).isNull();
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(kafka).send(eq(KafkaTopics.CHAT_REQUEST), eq("u"), event.capture());
        assertThat(((ChatRequestEvent) event.getValue()).eventId()).isEqualTo(result.request().id() + ":PENDING");
        verify(messaging).convertAndSendToUser(eq("u"), eq(ChatRequestService.UPDATES_DESTINATION), any());
        verify(chatService, never()).openPrivate(any(), any());
    }

    @Test
    void ac3_retrySendingTheSameRequestAgainReturnsExistingPendingOneWithoutDuplicatePush() {
        ChatRequest pending = pending("req-1", "s", null);
        when(requests.findFirstBySenderKeyAndRecipientIdAndStatus("user:s", "u", ChatRequestStatus.PENDING))
                .thenReturn(Optional.of(pending));

        var result = service.send("s", "u", null);

        assertThat(result.created()).isFalse();
        assertThat(result.request().id()).isEqualTo("req-1");
        verify(requests, never()).insert(any(ChatRequest.class));
        verify(kafka, never()).send(anyString(), anyString(), any());
        verify(messaging, never()).convertAndSendToUser(anyString(), anyString(), any());
    }

    @Test
    void ac3_concurrentDuplicateLosingTheUniqueIndexReturnsTheWinner() {
        ChatRequest winner = pending("req-win", "s", null);
        when(requests.insert(any(ChatRequest.class))).thenThrow(new DuplicateKeyException("one_pending_per_pair"));
        when(requests.findFirstBySenderKeyAndRecipientIdAndStatus("user:s", "u", ChatRequestStatus.PENDING))
                .thenReturn(Optional.empty(), Optional.of(winner));

        var result = service.send("s", "u", null);

        assertThat(result.created()).isFalse();
        assertThat(result.request().id()).isEqualTo("req-win");
        verify(kafka, never()).send(anyString(), anyString(), any());
    }

    @Test
    void ac3_retryAfterRejectCreatesNewPendingRequestCleanly() {
        // Previous request was REJECTED -> no PENDING row matches -> new PENDING request is stored.
        var retried = service.send("s", "u", null, "thử gửi lại");

        assertThat(retried.created()).isTrue();
        assertThat(retried.request().status()).isEqualTo(ChatRequestStatus.PENDING);
        assertThat(retried.request().note()).isEqualTo("thử gửi lại");
        verify(requests).insert(any(ChatRequest.class));
        verify(messaging).convertAndSendToUser(eq("u"), eq(ChatRequestService.UPDATES_DESTINATION), any());
    }

    @Test
    void reversePersonalRequestWhileOtherSideIsPendingReturnsConflict() {
        when(requests.findFirstBySenderKeyAndRecipientIdAndStatus("user:u", "s", ChatRequestStatus.PENDING))
                .thenReturn(Optional.of(ChatRequest.builder().id("rev-1").senderId("u").recipientId("s")
                        .senderKey("user:u").status(ChatRequestStatus.PENDING).build()));

        assertCode(() -> service.send("s", "u", null), "REVERSE_REQUEST_PENDING");
        verify(requests, never()).insert(any(ChatRequest.class));
    }

    @Test
    void invalidTargetsAreRefused() {
        assertThatThrownBy(() -> service.send("s", "s", null)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.send("s", " s ", null)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.send("s", " ", null)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.send("s", "u", null, "x".repeat(501))).isInstanceOf(BadRequestException.class);

        when(access.requireNotBlocked("s", "friend")).thenReturn(new Relationship(false, true));
        assertCode(() -> service.send("s", "friend", null), "ALREADY_FRIENDS");

        when(requests.existsPersonalBetween("s", "open", ChatRequestStatus.ACCEPTED)).thenReturn(true);
        assertCode(() -> service.send("s", "open", null), "CHAT_ALREADY_OPEN");

        doThrow(new ForbiddenException(DirectChatAccess.BLOCKED, "blocked")).when(access).requireNotBlocked("s", "blocker");
        assertThatThrownBy(() -> service.send("s", "blocker", null)).isInstanceOf(ForbiddenException.class);
        verify(requests, never()).insert(any(ChatRequest.class));
    }

    @Test
    void fanpageRequestNeedsAnOfficialFanpageManagerAndHidesTheManagerFromTheRecipient() {
        doThrow(new ForbiddenException(DirectChatAccess.FANPAGE_CHAT_NOT_ALLOWED, "no"))
                .when(access).requireFanpageSender("unverified", "m");
        assertThatThrownBy(() -> service.send("m", "u", "unverified")).isInstanceOf(ForbiddenException.class);
        verify(requests, never()).insert(any(ChatRequest.class));

        // Friends still need a request when the Fanpage, not the person, writes.
        when(access.requireNotBlocked("m", "u")).thenReturn(new Relationship(false, true));
        var sent = service.send("m", "u", "page");
        assertThat(sent.created()).isTrue();
        assertThat(sent.request().senderId()).isEqualTo("m");

        ChatRequest stored = pending("req-p", "m", "page");
        when(requests.findByRecipientIdAndStatusOrderByCreatedAtDesc("u", ChatRequestStatus.PENDING))
                .thenReturn(List.of(stored));
        var incoming = service.incoming("u");
        assertThat(incoming).singleElement().satisfies(view -> {
            assertThat(view.fanpageId()).isEqualTo("page");
            assertThat(view.senderId()).isNull();
        });
    }

    @Test
    void ac2_acceptOpensOneConversationAndRepeatingItReturnsTheSameOne() {
        ChatRequest pending = pending("req-1", "s", null);
        ChatRequest accepted = copy(pending, ChatRequestStatus.ACCEPTED);
        when(requests.findById("req-1")).thenReturn(Optional.of(pending), Optional.of(accepted));
        when(store.decide("req-1", "u", ChatRequestStatus.ACCEPTED, NOW)).thenReturn(Optional.of(accepted));
        Conversation conversation = Conversation.builder().id("dm:s:u").type(ConversationType.PRIVATE).build();
        when(chatService.openPrivate("s", "u")).thenReturn(conversation);

        var first = service.accept("req-1", "u");
        var second = service.accept("req-1", "u");

        assertThat(first.status()).isEqualTo(ChatRequestStatus.ACCEPTED);
        assertThat(first.conversationId()).isEqualTo("dm:s:u");
        assertThat(second.conversationId()).isEqualTo("dm:s:u");
        verify(store).decide("req-1", "u", ChatRequestStatus.ACCEPTED, NOW);
        verify(store, times(2)).attachConversation("req-1", "dm:s:u");
        verify(store, times(2)).settleReversePersonal("u", "s", "dm:s:u", NOW);
        // Only the accept that changed the state is announced.
        verify(kafka, times(1)).send(eq(KafkaTopics.CHAT_REQUEST), eq("u"), any());
        verify(messaging).convertAndSendToUser(eq("s"), eq(ChatRequestService.UPDATES_DESTINATION), any());
    }

    @Test
    void ac2_rejectCreatesNoConversationAndALaterAcceptIsRefused() {
        ChatRequest pending = pending("req-1", "s", null);
        ChatRequest rejected = copy(pending, ChatRequestStatus.REJECTED);
        when(requests.findById("req-1")).thenReturn(Optional.of(pending), Optional.of(rejected));
        when(store.decide("req-1", "u", ChatRequestStatus.REJECTED, NOW)).thenReturn(Optional.of(rejected));

        assertThat(service.reject("req-1", "u").status()).isEqualTo(ChatRequestStatus.REJECTED);
        assertThat(service.reject("req-1", "u").status()).isEqualTo(ChatRequestStatus.REJECTED);
        assertCode(() -> service.accept("req-1", "u"), "CHAT_REQUEST_REJECTED");
        verify(chatService, never()).openPrivate(any(), any());
        verify(kafka, never()).send(anyString(), anyString(), any());
    }

    @Test
    void acceptLosingARaceToRejectOpensNothing() {
        ChatRequest pending = pending("req-1", "s", null);
        when(requests.findById("req-1"))
                .thenReturn(Optional.of(pending), Optional.of(copy(pending, ChatRequestStatus.REJECTED)));
        when(store.decide("req-1", "u", ChatRequestStatus.ACCEPTED, NOW)).thenReturn(Optional.empty());

        assertCode(() -> service.accept("req-1", "u"), "CHAT_REQUEST_REJECTED");
        verify(chatService, never()).openPrivate(any(), any());
    }

    @Test
    void rejectLosingARaceToAcceptIsRefused() {
        ChatRequest pending = pending("req-1", "s", null);
        when(requests.findById("req-1"))
                .thenReturn(Optional.of(pending), Optional.of(copy(pending, ChatRequestStatus.ACCEPTED)));
        when(store.decide("req-1", "u", ChatRequestStatus.REJECTED, NOW)).thenReturn(Optional.empty());

        assertCode(() -> service.reject("req-1", "u"), "CHAT_REQUEST_ACCEPTED");
    }

    @Test
    void onlyTheRecipientMayDecideAndOldRequestsAreRecheckedAtAccept() {
        ChatRequest pending = pending("req-1", "s", null);
        when(requests.findById("req-1")).thenReturn(Optional.of(pending));
        assertThatThrownBy(() -> service.accept("req-1", "s")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.reject("req-1", "intruder")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get("req-1", "intruder")).isInstanceOf(ResourceNotFoundException.class);

        // A Block set after the request was sent stops the accept.
        doThrow(new ForbiddenException(DirectChatAccess.BLOCKED, "blocked")).when(access).requireNotBlocked("s", "u");
        assertThatThrownBy(() -> service.accept("req-1", "u")).isInstanceOf(ForbiddenException.class);

        // A Fanpage that lost its Official status cannot open a channel.
        ChatRequest fanpageRequest = pending("req-2", "m", "page");
        when(requests.findById("req-2")).thenReturn(Optional.of(fanpageRequest));
        doThrow(new ForbiddenException(DirectChatAccess.FANPAGE_CHAT_NOT_ALLOWED, "no"))
                .when(access).requireOfficialFanpage("page", "m");
        assertThatThrownBy(() -> service.accept("req-2", "u")).isInstanceOf(ForbiddenException.class);

        verify(store, never()).decide(anyString(), anyString(), any(), any());
        verify(chatService, never()).openPrivate(any(), any());
        verify(chatService, never()).openFanpage(any(), any(), any());
    }

    @Test
    void fanpageRequestsAreKeyedByTheFanpageSoASecondManagerGetsTheSamePendingRequest() {
        ChatRequest first = pending("req-p", "m1", "page");
        assertThat(first.getSenderKey()).isEqualTo("page:page");
        when(requests.findFirstBySenderKeyAndRecipientIdAndStatus("page:page", "u", ChatRequestStatus.PENDING))
                .thenReturn(Optional.of(first));

        var second = service.send("m2", "u", "page");

        assertThat(second.created()).isFalse();
        assertThat(second.request().id()).isEqualTo("req-p");
        // m2 does not learn which colleague sent it either.
        assertThat(second.request().senderId()).isNull();
        verify(requests, never()).insert(any(ChatRequest.class));
    }

    @Test
    void anotherManagerCannotOpenASecondConversationOnceTheFanpageRequestWasAccepted() {
        when(requests.findFirstBySenderKeyAndRecipientIdAndStatus("page:page", "u", ChatRequestStatus.ACCEPTED))
                .thenReturn(Optional.of(copy(pending("req-p", "m1", "page"), ChatRequestStatus.ACCEPTED)));

        assertCode(() -> service.send("m2", "u", "page"), "CHAT_ALREADY_OPEN");
        verify(requests, never()).insert(any(ChatRequest.class));
    }

    @Test
    void acceptingAFanpageRequestOpensTheFanpageConversationWithoutTheManagerId() {
        ChatRequest pending = pending("req-p", "m", "page");
        ChatRequest accepted = copy(pending, ChatRequestStatus.ACCEPTED);
        when(requests.findById("req-p")).thenReturn(Optional.of(pending));
        when(store.decide("req-p", "u", ChatRequestStatus.ACCEPTED, NOW)).thenReturn(Optional.of(accepted));
        when(access.fanpageManagers("page")).thenReturn(List.of("m"));
        Conversation conversation = Conversation.builder()
                .id("dm-page:page:u")
                .type(ConversationType.PRIVATE)
                .participantIds(new ArrayList<>(List.of("page", "u")))
                .fanpageId("page")
                .build();
        when(chatService.openFanpage("page", "u", "req-p")).thenReturn(conversation);

        var view = service.accept("req-p", "u");

        assertThat(view.conversationId()).isEqualTo("dm-page:page:u");
        assertThat(view.senderId()).isNull();
        // The sender's manager role is not required any more: the Fanpage's current managers take over.
        verify(access, never()).requireFanpageSender(anyString(), anyString());
        verify(access, never()).requireNotBlocked(anyString(), anyString());
        verify(chatService, never()).openPrivate(any(), any());
    }

    @Test
    void fanpageManagerHandoffRevokesFormerManagerAndNotifiesOnlyCurrentManagersEvenWhenFormerManagerIsBlocked() {
        ChatRequest pending = pending("req-p", "m1", "page");
        ChatRequest personal = pending("req-personal", "m1", null);
        ChatRequest accepted = copy(pending, ChatRequestStatus.ACCEPTED);
        when(requests.findById("req-p")).thenReturn(Optional.of(pending));
        when(requests.findBySenderIdAndStatusOrderByCreatedAtDesc("m1", ChatRequestStatus.PENDING))
                .thenReturn(List.of(pending, personal));
        when(requests.findByFanpageIdAndStatusOrderByCreatedAtDesc("page", ChatRequestStatus.PENDING))
                .thenReturn(List.of(pending));
        when(store.decide("req-p", "u", ChatRequestStatus.ACCEPTED, NOW)).thenReturn(Optional.of(accepted));
        Conversation conversation = Conversation.builder()
                .id("dm-page:page:u")
                .type(ConversationType.PRIVATE)
                .participantIds(new ArrayList<>(List.of("page", "u")))
                .fanpageId("page")
                .build();
        when(chatService.openFanpage("page", "u", "req-p")).thenReturn(conversation);

        // m1 lost manager role and is personally blocked by u; m2 is the current manager of Official Fanpage "page".
        when(access.isCurrentFanpageManager("page", "m1")).thenReturn(false);
        when(access.isCurrentFanpageManager("page", "m2")).thenReturn(true);
        when(access.fanpageManagers("page")).thenReturn(List.of("m2"));
        doThrow(new ForbiddenException(DirectChatAccess.BLOCKED, "blocked")).when(access).requireNotBlocked("m1", "u");

        // Former manager m1 cannot read or list the Fanpage request; current manager m2 can (without seeing m1).
        assertThatThrownBy(() -> service.get("req-p", "m1")).isInstanceOf(ResourceNotFoundException.class);
        assertThat(service.outgoing("m1")).extracting(ChatRequestService.View::id).containsExactly("req-personal");
        var m2View = service.get("req-p", "m2");
        assertThat(m2View.id()).isEqualTo("req-p");
        assertThat(m2View.fanpageId()).isEqualTo("page");
        assertThat(m2View.senderId()).isNull();
        assertThat(service.outgoingForFanpage("page", "m2"))
                .singleElement()
                .satisfies(view -> {
                    assertThat(view.id()).isEqualTo("req-p");
                    assertThat(view.senderId()).isNull();
                });

        // Recipient u accepts even though u personally blocked former manager m1.
        var acceptedView = service.accept("req-p", "u");
        assertThat(acceptedView.conversationId()).isEqualTo("dm-page:page:u");

        // STOMP and Kafka go only to current manager m2, never to former manager m1.
        ArgumentCaptor<ChatRequestService.View> pushed = ArgumentCaptor.forClass(ChatRequestService.View.class);
        verify(messaging).convertAndSendToUser(eq("m2"), eq(ChatRequestService.UPDATES_DESTINATION), pushed.capture());
        assertThat(pushed.getValue().conversationId()).isEqualTo("dm-page:page:u");
        assertThat(pushed.getValue().senderId()).isNull();
        verify(messaging, never()).convertAndSendToUser(eq("m1"), anyString(), any());

        ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(kafka).send(eq(KafkaTopics.CHAT_REQUEST), eq("u"), eventCaptor.capture());
        ChatRequestEvent event = (ChatRequestEvent) eventCaptor.getValue();
        assertThat(event.fanpageId()).isEqualTo("page");
        assertThat(event.senderId()).isNull();
        assertThat(event.notifyUserIds()).containsExactly("m2");
    }

    private static ChatRequest pending(String id, String senderId, String fanpageId) {
        return ChatRequest.builder()
                .id(id)
                .senderId(senderId)
                .fanpageId(fanpageId)
                .senderKey(ChatRequest.senderKey(senderId, fanpageId))
                .recipientId("u")
                .status(ChatRequestStatus.PENDING)
                .createdAt(NOW)
                .build();
    }

    private static ChatRequest copy(ChatRequest source, ChatRequestStatus status) {
        return ChatRequest.builder()
                .id(source.getId())
                .senderId(source.getSenderId())
                .fanpageId(source.getFanpageId())
                .senderKey(source.getSenderKey())
                .recipientId(source.getRecipientId())
                .status(status)
                .createdAt(source.getCreatedAt())
                .respondedAt(NOW)
                .build();
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getCode()).isEqualTo(code));
    }
}
