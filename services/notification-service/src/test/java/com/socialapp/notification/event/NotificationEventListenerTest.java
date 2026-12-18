package com.socialapp.notification.event;

import com.socialapp.common.event.ChatRequestEvent;
import com.socialapp.common.event.CommentCreatedEvent;
import com.socialapp.common.event.FollowEvent;
import com.socialapp.common.event.FriendRequestEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.MessageEvent;
import com.socialapp.common.event.PlaceModerationEvent;
import com.socialapp.common.event.PlaceRecommendationEvent;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.common.event.PostTaggedEvent;
import com.socialapp.common.event.ReactionEvent;
import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.dto.NotificationResponse;
import com.socialapp.notification.repository.NotificationRepository;
import com.socialapp.notification.service.NotificationService;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for NotificationEventListener's @KafkaListener methods,
 * invoked directly (no real Kafka broker). Wraps a real NotificationService
 * around a mocked repository + SimpMessagingTemplate so both the "was a
 * notification created" outcome and its exact recipient/actor/type/message
 * are verified, alongside every documented skip condition.
 */
@ExtendWith(MockitoExtension.class)
class NotificationEventListenerTest {

    @Mock
    private NotificationRepository notificationRepository;

    private SimpMessagingTemplate messagingTemplate;
    private NotificationEventListener listener;

    @Test
    void deserializesPythonRecommendationAndNotifiesItsRecipient() {
        var headers = new RecordHeaders().add("__TypeId__",
                "com.socialapp.common.event.PlaceRecommendationEvent".getBytes(StandardCharsets.UTF_8));
        byte[] json = """
                {"eventId":"e1","recipientId":"minh","placeId":"quiet-cafe",
                 "placeName":"Cà phê Lặng","reason":"được khen yên tĩnh",
                 "occurredAt":"2026-11-28T00:00:00+00:00"}
                """.getBytes(StandardCharsets.UTF_8);
        when(notificationRepository.insert(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        try (var deserializer = new JsonDeserializer<PlaceRecommendationEvent>()) {
            deserializer.addTrustedPackages("com.socialapp.common.event");
            listener.onPlaceRecommendation(deserializer.deserialize(KafkaTopics.PLACE_RECOMMENDATION, headers, json));
        }

        var inserted = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(inserted.capture());
        assertThat(inserted.getValue().getType()).isEqualTo(NotificationType.PLACE_RECOMMENDATION);
        assertThat(inserted.getValue().getRecipientId()).isEqualTo("minh");
        assertThat(inserted.getValue().getActorId()).isNull();
        assertThat(inserted.getValue().getTargetId()).isEqualTo("quiet-cafe");
        assertThat(inserted.getValue().getCreatedAt()).isEqualTo(Instant.parse("2026-11-28T00:00:00Z"));
    }

    @BeforeEach
    void setUp() {
        messagingTemplate = mock(SimpMessagingTemplate.class);
        NotificationService notificationService = new NotificationService(notificationRepository, messagingTemplate,
                com.socialapp.notification.service.TestAccess.allowAll());
        listener = new NotificationEventListener(notificationService);
    }

    private void stubSaveEcho() {
        when(notificationRepository.insert(any(Notification.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    // ---- FriendRequestEvent ----

    @Test
    void onFriendRequest_pending_notifiesTargetUserFromRequester() {
        stubSaveEcho();
        FriendRequestEvent event = new FriendRequestEvent("alice", "bob", "PENDING", Instant.now());

        listener.onFriendRequest(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("bob");
        assertThat(captor.getValue().getActorId()).isEqualTo("alice");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.FRIEND_REQUEST);
        assertThat(captor.getValue().getMessage()).isEqualTo("Someone sent you a friend request");
    }

    @Test
    void onFriendRequest_accepted_notifiesOriginalRequesterFromTarget() {
        stubSaveEcho();
        FriendRequestEvent event = new FriendRequestEvent("alice", "bob", "ACCEPTED", Instant.now());

        listener.onFriendRequest(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("alice");
        assertThat(captor.getValue().getActorId()).isEqualTo("bob");
        assertThat(captor.getValue().getTargetType()).isEqualTo("USER");
        assertThat(captor.getValue().getTargetId()).isEqualTo("bob");
        assertThat(captor.getValue().getMessage()).isEqualTo("Your friend request was accepted");
    }

    @Test
    void onFriendRequest_declined_noNotificationCreated() {
        FriendRequestEvent event = new FriendRequestEvent("alice", "bob", "DECLINED", Instant.now());

        listener.onFriendRequest(event);

        verify(notificationRepository, never()).insert(any(Notification.class));
    }

    // ---- CommentCreatedEvent ----

    @Test
    void onCommentCreated_authorNotOwner_notifiesPostOwner() {
        stubSaveEcho();
        CommentCreatedEvent event = new CommentCreatedEvent("c1", "POST", "post-1", "alice", "bob", null, Instant.now());

        listener.onCommentCreated(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("bob");
        assertThat(captor.getValue().getActorId()).isEqualTo("alice");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.COMMENT);
        assertThat(captor.getValue().getTargetType()).isEqualTo("POST");
        assertThat(captor.getValue().getTargetId()).isEqualTo("post-1");
    }

    @Test
    void onCommentCreated_authorIsOwner_selfCommentSkipped() {
        CommentCreatedEvent event = new CommentCreatedEvent("c1", "POST", "post-1", "alice", "alice", null, Instant.now());

        listener.onCommentCreated(event);

        verify(notificationRepository, never()).insert(any(Notification.class));
    }

    // ---- ReactionEvent ----

    @Test
    void onReaction_notRemovedAndNotSelf_notifiesTargetOwner() {
        stubSaveEcho();
        ReactionEvent event = new ReactionEvent("r1", "POST", "post-1", "bob", "alice", "LIKE", false, Instant.now());

        listener.onReaction(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("bob");
        assertThat(captor.getValue().getActorId()).isEqualTo("alice");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.REACTION);
        assertThat(captor.getValue().getMessage()).isEqualTo("Someone reacted to your post");
    }

    @Test
    void onReaction_removed_skipped() {
        ReactionEvent event = new ReactionEvent("r1", "POST", "post-1", "bob", "alice", "LIKE", true, Instant.now());

        listener.onReaction(event);

        verify(notificationRepository, never()).insert(any(Notification.class));
    }

    @Test
    void onReaction_selfReaction_skipped() {
        ReactionEvent event = new ReactionEvent("r1", "POST", "post-1", "alice", "alice", "LIKE", false, Instant.now());

        listener.onReaction(event);

        verify(notificationRepository, never()).insert(any(Notification.class));
    }

    // ---- MessageEvent ----

    @Test
    void onMessage_hasRecipient_notifiesRecipientWithPreview() {
        stubSaveEcho();
        MessageEvent event = new MessageEvent("m1", "conv-1", "alice", "bob", "hey there!", Instant.now());

        listener.onMessage(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("bob");
        assertThat(captor.getValue().getActorId()).isEqualTo("alice");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.MESSAGE);
        assertThat(captor.getValue().getTargetType()).isEqualTo("CONVERSATION");
        assertThat(captor.getValue().getTargetId()).isEqualTo("conv-1");
        assertThat(captor.getValue().getMessage()).isEqualTo("New message: hey there!");
    }

    @Test
    void onMessage_previewLongerThan60Chars_isTruncatedWithEllipsis() {
        stubSaveEcho();
        String longPreview = "x".repeat(80);
        MessageEvent event = new MessageEvent("m1", "conv-1", "alice", "bob", longPreview, Instant.now());

        listener.onMessage(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        String expectedTruncated = "x".repeat(60) + "...";
        assertThat(captor.getValue().getMessage()).isEqualTo("New message: " + expectedTruncated);
    }

    @Test
    void onMessage_nullRecipient_skipped() {
        MessageEvent event = new MessageEvent("m1", "conv-1", "alice", null, "hey", Instant.now());

        listener.onMessage(event);

        verify(notificationRepository, never()).insert(any(Notification.class));
    }

    // ---- PostTaggedEvent ----

    @Test
    void onPostTagged_authorNotTaggedUser_notifiesTaggedUser() {
        stubSaveEcho();
        PostTaggedEvent event = new PostTaggedEvent("post-1", "alice", "bob", Instant.now());

        listener.onPostTagged(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("bob");
        assertThat(captor.getValue().getActorId()).isEqualTo("alice");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.TAG);
        assertThat(captor.getValue().getTargetType()).isEqualTo("POST");
        assertThat(captor.getValue().getTargetId()).isEqualTo("post-1");
    }

    @Test
    void onPostTagged_authorTaggedSelf_skipped() {
        PostTaggedEvent event = new PostTaggedEvent("post-1", "alice", "alice", Instant.now());

        listener.onPostTagged(event);

        verify(notificationRepository, never()).insert(any(Notification.class));
    }

    // ---- FollowEvent ----

    @Test
    void onFollow_notifiesFollowee() {
        stubSaveEcho();
        FollowEvent event = new FollowEvent("alice", "bob", Instant.now());

        listener.onFollow(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("bob");
        assertThat(captor.getValue().getActorId()).isEqualTo("alice");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.FOLLOW);
        assertThat(captor.getValue().getTargetType()).isEqualTo("USER");
        assertThat(captor.getValue().getTargetId()).isEqualTo("alice");
    }

    // ---- PostDiscardedEvent (SE214-29 / AT-04, AT-22) ----

    @Test
    void onPostDiscarded_proposalRejected_notifiesAuthorWithoutRetryAt() {
        Instant occurredAt = Instant.parse("2026-11-25T10:00:00Z");
        when(notificationRepository.insert(any(Notification.class))).thenAnswer(inv -> inv.getArgument(0));
        PostDiscardedEvent event = new PostDiscardedEvent(
                "evt-reject-1", "post-pending-1", "proposal-1", "author-1", "admin-1",
                "PROPOSAL_REJECTED", "Không xác minh được địa điểm", null, 2, occurredAt);

        listener.onPostDiscarded(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        Notification saved = captor.getValue();
        assertThat(saved.getId()).isEqualTo("post-discarded:evt-reject-1");
        assertThat(saved.getRecipientId()).isEqualTo("author-1");
        assertThat(saved.getActorId()).isEqualTo("admin-1");
        assertThat(saved.getType()).isEqualTo(NotificationType.POST_DISCARDED);
        assertThat(saved.getTargetType()).isEqualTo("PROPOSAL");
        assertThat(saved.getTargetId()).isEqualTo("proposal-1");
        assertThat(saved.getMessage()).isEqualTo("Không xác minh được địa điểm");
        ArgumentCaptor<NotificationResponse> pushed = ArgumentCaptor.forClass(NotificationResponse.class);
        verify(messagingTemplate).convertAndSendToUser(eq("author-1"), eq("/queue/notifications"), pushed.capture());
        assertThat(pushed.getValue().id()).isEqualTo(saved.getId());
        assertThat(pushed.getValue().restricted()).isFalse();
    }

    @Test
    void onPostDiscarded_reviewCooldown_notifiesAuthorWithRetryAtAndDeduplicatesRedelivery() {
        Instant occurredAt = Instant.parse("2026-11-25T10:00:00Z");
        Instant retryAt = Instant.parse("2026-12-25T10:00:00Z");
        PostDiscardedEvent event = new PostDiscardedEvent(
                "evt-cooldown-1", "post-review-2", "proposal-2", "author-1", "admin-1",
                "REVIEW_COOLDOWN", "REVIEW requires 30 days between publications", retryAt, 2, occurredAt);

        Notification persisted = Notification.builder()
                .id("post-discarded:evt-cooldown-1")
                .recipientId("author-1")
                .actorId("admin-1")
                .type(NotificationType.POST_DISCARDED)
                .targetType("POST")
                .targetId("post-review-2")
                .message("REVIEW requires 30 days between publications. Có thể tạo REVIEW mới từ 2026-12-25T10:00:00Z")
                .createdAt(occurredAt)
                .build();
        when(notificationRepository.insert(any(Notification.class)))
                .thenAnswer(inv -> inv.getArgument(0))
                .thenThrow(new DuplicateKeyException("duplicate"));
        when(notificationRepository.findById("post-discarded:evt-cooldown-1"))
                .thenReturn(Optional.of(persisted));

        listener.onPostDiscarded(event);
        listener.onPostDiscarded(event);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues().get(0).getMessage()).contains("2026-12-25T10:00:00Z");
        ArgumentCaptor<NotificationResponse> pushed = ArgumentCaptor.forClass(NotificationResponse.class);
        verify(messagingTemplate, times(2)).convertAndSendToUser(eq("author-1"), eq("/queue/notifications"), pushed.capture());
        assertThat(pushed.getAllValues().get(0).id()).isEqualTo("post-discarded:evt-cooldown-1");
        assertThat(pushed.getAllValues().get(1).message()).isEqualTo(persisted.getMessage());
        verify(notificationRepository, never()).save(any());
    }

    // ---- Idempotent ids: the same event redelivered maps to the same notification ----

    @Test
    void everySocialEventGetsAnIdDerivedFromTheEventItself() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-11-28T01:02:03Z");
        listener.onFriendRequest(new FriendRequestEvent("alice", "bob", "PENDING", at));
        listener.onCommentCreated(new CommentCreatedEvent("c1", "POST", "post-1", "alice", "bob", null, at));
        listener.onReaction(new ReactionEvent("r1", "POST", "post-1", "bob", "alice", "LIKE", false, at));
        listener.onMessage(new MessageEvent("m1", "conv-1", "alice", "bob", "hi", at));
        listener.onPostTagged(new PostTaggedEvent("post-1", "alice", "bob", at));
        listener.onFollow(new FollowEvent("alice", "bob", at));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(6)).insert(captor.capture());
        assertThat(captor.getAllValues()).extracting(Notification::getId).containsExactly(
                "friend-request:alice:bob:PENDING:" + at.toEpochMilli(),
                "comment:c1",
                "reaction:r1",
                "message:m1",
                "tag:post-1:bob",
                "follow:alice:bob:" + at.toEpochMilli());
        assertThat(captor.getAllValues()).extracting(Notification::getCreatedAt).containsOnly(at);
    }

    @Test
    void redeliveredCommentEventDoesNotCreateASecondNotification() {
        Instant at = Instant.parse("2026-11-28T01:02:03Z");
        CommentCreatedEvent event = new CommentCreatedEvent("c1", "POST", "post-1", "alice", "bob", null, at);
        Notification first = Notification.builder().id("comment:c1").recipientId("bob").actorId("alice")
                .type(NotificationType.COMMENT).targetType("POST").targetId("post-1").read(true).createdAt(at).build();
        when(notificationRepository.insert(any(Notification.class)))
                .thenAnswer(inv -> inv.getArgument(0))
                .thenThrow(new DuplicateKeyException("duplicate"));
        when(notificationRepository.findById("comment:c1")).thenReturn(Optional.of(first));

        listener.onCommentCreated(event);
        listener.onCommentCreated(event);

        verify(notificationRepository, times(2)).insert(any(Notification.class));
        verify(notificationRepository, never()).save(any());
        assertThat(first.isRead()).isTrue();
    }

    // ---- PlaceModerationEvent ----

    @Test
    void onPlaceModeration_notifiesProposerOnceByEventId() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-11-28T01:02:03Z");
        listener.onPlaceModeration(new PlaceModerationEvent("evt-1", PlaceModerationEvent.PROPOSAL_DECIDED,
                "proposer", "admin", "PROPOSAL", "proposal-1", "REJECTED", "Không tồn tại", at));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).insert(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo("place-moderation:evt-1");
        assertThat(captor.getValue().getRecipientId()).isEqualTo("proposer");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.PLACE_PROPOSAL);
        assertThat(captor.getValue().getMessage()).contains("Không tồn tại");
    }

    @Test
    void onPlaceModeration_withoutEventIdOrRecipient_isIgnored() {
        Instant at = Instant.now();
        listener.onPlaceModeration(new PlaceModerationEvent(null, PlaceModerationEvent.PROPOSAL_DECIDED,
                "proposer", "admin", "PLACE", "p", "APPROVED", null, at));
        listener.onPlaceModeration(new PlaceModerationEvent("e", PlaceModerationEvent.PENDING_POST_PUBLISHED,
                " ", "admin", "POST", "p", "APPROVED", null, at));

        verify(notificationRepository, never()).insert(any(Notification.class));
    }

    // ---- ChatRequestEvent (SE214-44) ----

    @Test
    void onChatRequest_pendingPersonalAndFanpage_hidesFanpageManagerAndNotifiesRecipient() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-11-28T01:02:03Z");
        listener.onChatRequest(new ChatRequestEvent("req-1:PENDING", "req-1", "stranger", null, "bob", "PENDING", null, at));
        listener.onChatRequest(new ChatRequestEvent("req-2:PENDING", "req-2", "manager-1", "page-1", "bob", "PENDING", null, at));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(2)).insert(captor.capture());

        Notification personal = captor.getAllValues().get(0);
        assertThat(personal.getId()).isEqualTo("chat-request:req-1:PENDING");
        assertThat(personal.getRecipientId()).isEqualTo("bob");
        assertThat(personal.getActorId()).isEqualTo("stranger");
        assertThat(personal.getType()).isEqualTo(NotificationType.CHAT_REQUEST);
        assertThat(personal.getTargetType()).isEqualTo("CHAT_REQUEST");
        assertThat(personal.getTargetId()).isEqualTo("req-1");

        Notification fanpage = captor.getAllValues().get(1);
        assertThat(fanpage.getId()).isEqualTo("chat-request:req-2:PENDING");
        assertThat(fanpage.getRecipientId()).isEqualTo("bob");
        assertThat(fanpage.getActorId()).isNull();
        assertThat(fanpage.getType()).isEqualTo(NotificationType.CHAT_REQUEST);
    }

    @Test
    void onChatRequest_acceptedNotifiesSenderAndRejectedIsIgnored() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-11-28T01:02:03Z");
        listener.onChatRequest(new ChatRequestEvent("req-1:ACCEPTED", "req-1", "stranger", null, "bob", "ACCEPTED", "dm:bob:stranger", at));
        listener.onChatRequest(new ChatRequestEvent("req-3:REJECTED", "req-3", "stranger", null, "bob", "REJECTED", null, at));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(1)).insert(captor.capture());
        assertThat(captor.getValue().getRecipientId()).isEqualTo("stranger");
        assertThat(captor.getValue().getActorId()).isEqualTo("bob");
        assertThat(captor.getValue().getType()).isEqualTo(NotificationType.CHAT_REQUEST_ACCEPTED);
        assertThat(captor.getValue().getTargetId()).isEqualTo("dm:bob:stranger");
    }

    @Test
    void onChatRequest_acceptedFanpage_notifiesOnlyCurrentManagersAndNeverFormerSender() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-11-28T01:02:03Z");
        listener.onChatRequest(new ChatRequestEvent(
                "req-fp:ACCEPTED", "req-fp", "former-manager", "page-1", "bob", "ACCEPTED",
                "dm-page:page-1:bob", java.util.List.of("m2", "m3", "m2"), at));
        // Even if a legacy Fanpage event has no notifyUserIds, it must never fall back to senderId.
        listener.onChatRequest(new ChatRequestEvent(
                "req-fp-legacy:ACCEPTED", "req-fp-legacy", "former-manager", "page-1", "bob", "ACCEPTED",
                "dm-page:page-1:bob", null, at));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues()).extracting(Notification::getRecipientId).containsExactly("m2", "m3");
        assertThat(captor.getAllValues()).extracting(Notification::getId)
                .containsExactly("chat-request:req-fp:ACCEPTED:m2", "chat-request:req-fp:ACCEPTED:m3");
        assertThat(captor.getAllValues()).extracting(Notification::getActorId).containsOnly("bob");
        assertThat(captor.getAllValues()).extracting(Notification::getType)
                .containsOnly(NotificationType.CHAT_REQUEST_ACCEPTED);
        assertThat(captor.getAllValues()).extracting(Notification::getTargetId).containsOnly("dm-page:page-1:bob");
    }

    @Test
    void onReaction_commentReactionPreservesParentPostTargetWhenAvailable() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-12-01T08:00:00Z");

        // 1. Self-comment remembered in cache -> later reaction deep-links to parent POST
        listener.onCommentCreated(new CommentCreatedEvent("c-self", "POST", "post-99", "alice", "alice", null, at));
        listener.onReaction(new ReactionEvent("r-self", "COMMENT", "c-self", "alice", "bob", "LIKE", false, at));

        // 2. Stored comment notification in Mongo -> reaction resolves parent POST from repository
        when(notificationRepository.findById("comment:c-stored")).thenReturn(Optional.of(
                Notification.builder().id("comment:c-stored").targetType("POST").targetId("post-77").build()));
        listener.onReaction(new ReactionEvent("r-stored", "COMMENT", "c-stored", "carol", "bob", "LOVE", false, at));

        // 3. Unknown legacy comment -> falls back cleanly to COMMENT target
        when(notificationRepository.findById("comment:c-legacy")).thenReturn(Optional.empty());
        listener.onReaction(new ReactionEvent("r-legacy", "COMMENT", "c-legacy", "dave", "bob", "LIKE", false, at));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(3)).insert(captor.capture());

        Notification first = captor.getAllValues().get(0);
        assertThat(first.getTargetType()).isEqualTo("POST");
        assertThat(first.getTargetId()).isEqualTo("post-99");
        assertThat(first.getMessage()).isEqualTo("Someone reacted to your comment");

        Notification second = captor.getAllValues().get(1);
        assertThat(second.getTargetType()).isEqualTo("POST");
        assertThat(second.getTargetId()).isEqualTo("post-77");
        assertThat(second.getMessage()).isEqualTo("Someone reacted to your comment");

        Notification third = captor.getAllValues().get(2);
        assertThat(third.getTargetType()).isEqualTo("COMMENT");
        assertThat(third.getTargetId()).isEqualTo("c-legacy");
    }

    @Test
    void onMessage_fanpageConversationFanout_usesPerRecipientIdsSoAllManagersAreNotified() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-12-01T09:00:00Z");

        listener.onMessage(new MessageEvent("msg-fp-1", "dm-page:page-1:cust-1", "cust-1", "mgr-1", "Quán mở cửa không?", at));
        listener.onMessage(new MessageEvent("msg-fp-1", "dm-page:page-1:cust-1", "cust-1", "mgr-2", "Quán mở cửa không?", at));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues()).extracting(Notification::getId)
                .containsExactly("message:msg-fp-1:mgr-1", "message:msg-fp-1:mgr-2");
        assertThat(captor.getAllValues()).extracting(Notification::getRecipientId)
                .containsExactly("mgr-1", "mgr-2");
        assertThat(captor.getAllValues()).extracting(Notification::getTargetId)
                .containsOnly("dm-page:page-1:cust-1");
    }

    @Test
    void notifyCommentReply_notifiesParentAuthorWithoutDuplicateOrSelfNotification() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-12-01T10:00:00Z");

        // Post owner (alice) replies to bob's comment -> bob gets notified
        CommentCreatedEvent ownerReply = new CommentCreatedEvent("c2", "POST", "post-1", "alice", "alice", "c1", at);
        listener.notifyCommentReply(ownerReply, "bob");

        // Self-reply -> skipped
        listener.notifyCommentReply(ownerReply, "alice");

        // Parent author is already post owner (targetOwnerId) -> skipped (avoids duplicate with post-owner comment notif)
        CommentCreatedEvent thirdPartyReplyToOwner = new CommentCreatedEvent("c3", "POST", "post-1", "carol", "alice", "c1", at);
        listener.notifyCommentReply(thirdPartyReplyToOwner, "alice");

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(1)).insert(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo("comment-reply:c2:bob");
        assertThat(captor.getValue().getRecipientId()).isEqualTo("bob");
        assertThat(captor.getValue().getActorId()).isEqualTo("alice");
        assertThat(captor.getValue().getTargetType()).isEqualTo("POST");
        assertThat(captor.getValue().getTargetId()).isEqualTo("post-1");
        assertThat(captor.getValue().getMessage()).isEqualTo("Someone replied to your comment");
    }

    @Test
    void onCommentCreated_withParentAuthorId_notifiesBothPostOwnerAndParentCommentAuthor() {
        stubSaveEcho();
        Instant at = Instant.parse("2026-12-01T11:00:00Z");

        // carol replies to bob's comment on alice's post -> alice gets COMMENT, bob gets comment-reply
        CommentCreatedEvent reply = new CommentCreatedEvent(
                "c-reply-1", "POST", "post-42", "carol", "alice", "c-parent-1", "bob", at);
        listener.onCommentCreated(reply);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues()).extracting(Notification::getId)
                .containsExactly("comment:c-reply-1", "comment-reply:c-reply-1:bob");
        assertThat(captor.getAllValues()).extracting(Notification::getRecipientId)
                .containsExactly("alice", "bob");
        assertThat(captor.getAllValues()).extracting(Notification::getActorId)
                .containsOnly("carol");
        assertThat(captor.getAllValues()).extracting(Notification::getTargetId)
                .containsOnly("post-42");
    }
}
