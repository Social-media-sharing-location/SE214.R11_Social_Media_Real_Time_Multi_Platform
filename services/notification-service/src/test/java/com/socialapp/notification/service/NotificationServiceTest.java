package com.socialapp.notification.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.event.PlaceModerationEvent;
import com.socialapp.common.event.PlaceRecommendationEvent;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.notification.client.UserRelationshipClient;
import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.dto.NotificationResponse;
import com.socialapp.notification.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * NotificationService with a mocked repository and WebSocket template, and an access policy whose
 * post/comment/relationship answers are controlled per test. Covers the recipient-only API, event
 * deduplication and the read-time privacy rules: owner, stranger, Friend/Follow-only, Block and a
 * privacy change after the notification was created.
 */
class NotificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-28T00:00:00Z");

    private NotificationRepository repository;
    private SimpMessagingTemplate messaging;
    private NotificationService service;

    /** "postId:viewerId" pairs the post-service would allow; everything else is not readable. */
    private final Set<String> readablePosts = new HashSet<>();
    /** "a:b" pairs with a block in either direction. */
    private final Set<String> blocks = new HashSet<>();
    private boolean postServiceDown;
    private boolean userServiceDown;
    private final AtomicInteger postChecks = new AtomicInteger();

    @BeforeEach
    void setUp() {
        repository = mock(NotificationRepository.class);
        messaging = mock(SimpMessagingTemplate.class);
        NotificationAccessPolicy policy = new NotificationAccessPolicy(
                (post, viewer) -> {
                    postChecks.incrementAndGet();
                    if (postServiceDown) throw new IllegalStateException("post-service unavailable");
                    boolean readable = readablePosts.contains(post + ":" + viewer);
                    return new ContentAccessResponse(readable, readable, null);
                },
                (comment, viewer) -> new ContentAccessResponse(true, readablePosts.contains(comment + ":" + viewer), null),
                (author, viewer) -> {
                    if (userServiceDown) throw new IllegalStateException("user-service unavailable");
                    boolean blocked = blocks.contains(author + ":" + viewer) || blocks.contains(viewer + ":" + author);
                    return new UserRelationshipClient.Relationship(blocked, false);
                });
        service = new NotificationService(repository, messaging, policy);
        when(repository.insert(any(Notification.class))).thenAnswer(call -> call.getArgument(0));
        when(repository.save(any(Notification.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static Notification tag(String id, String recipient, String actor, String post) {
        return Notification.builder().id(id).recipientId(recipient).actorId(actor).type(NotificationType.TAG)
                .targetType("POST").targetId(post).message("Someone tagged you in a post").createdAt(NOW).build();
    }

    private List<NotificationResponse> listFor(String user, Notification... stored) {
        Pageable pageable = PageRequest.of(0, 20);
        when(repository.findByRecipientIdOrderByCreatedAtDesc(user, pageable)).thenReturn(new PageImpl<>(List.of(stored), pageable, stored.length));
        return service.getMyNotifications(user, pageable).getContent();
    }

    // ---- AC1: only the recipient's own notifications ----

    @Test
    void listQueriesOnlyTheCallersNotifications() {
        readablePosts.add("post-1:bob");
        List<NotificationResponse> mine = listFor("bob", tag("n1", "bob", "alice", "post-1"));

        assertThat(mine).extracting(NotificationResponse::id).containsExactly("n1");
        verify(repository).findByRecipientIdOrderByCreatedAtDesc(eq("bob"), any());
        verify(repository, never()).findByRecipientIdOrderByCreatedAtDesc(eq("alice"), any());
    }

    @Test
    void anotherUsersNotificationIsNotFoundForReadAndDeleteAndIsNeverChanged() {
        Notification bobs = tag("n1", "bob", "alice", "post-1");
        when(repository.findById("n1")).thenReturn(Optional.of(bobs));

        assertThatThrownBy(() -> service.markRead("n1", "eve")).isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Notification not found");
        assertThatThrownBy(() -> service.delete("n1", "eve")).isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Notification not found");
        when(repository.findById("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.markRead("missing", "eve")).isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Notification not found");

        assertThat(bobs.isRead()).isFalse();
        verify(repository, never()).save(any());
        verify(repository, never()).delete(any(Notification.class));
    }

    @Test
    void ownerMarksReadAndDeletes() {
        readablePosts.add("post-1:bob");
        Notification bobs = tag("n1", "bob", "alice", "post-1");
        when(repository.findById("n1")).thenReturn(Optional.of(bobs));

        NotificationResponse read = service.markRead("n1", "bob");
        assertThat(read.read()).isTrue();
        assertThat(read.actorId()).isEqualTo("alice");
        service.delete("n1", "bob");
        verify(repository).delete(bobs);
    }

    @Test
    void markAllReadTouchesOnlyTheCallersUnreadNotifications() {
        Notification n1 = tag("n1", "bob", "alice", "post-1");
        Notification n2 = tag("n2", "bob", "carol", "post-2");
        when(repository.findByRecipientIdAndReadFalse("bob")).thenReturn(List.of(n1, n2));

        service.markAllRead("bob");

        assertThat(n1.isRead()).isTrue();
        assertThat(n2.isRead()).isTrue();
        verify(repository).saveAll(List.of(n1, n2));
    }

    // ---- AC3/AC4: content and links follow access rights at read time ----

    @Test
    void friendsPostTagIsRestrictedForAStrangerAndFullForAFriend() {
        // alice tagged bob (friend) and eve (stranger, maybe Follow-only) in a FRIENDS post
        readablePosts.add("friends-post:bob");

        NotificationResponse friend = listFor("bob", tag("n1", "bob", "alice", "friends-post")).get(0);
        NotificationResponse stranger = listFor("eve", tag("n2", "eve", "alice", "friends-post")).get(0);

        assertThat(friend.restricted()).isFalse();
        assertThat(friend.actorId()).isEqualTo("alice");
        assertThat(friend.targetId()).isEqualTo("friends-post");
        assertThat(stranger.restricted()).isTrue();
        assertThat(stranger.actorId()).as("author of a post eve may not read stays hidden").isNull();
        assertThat(stranger.targetId()).isNull();
        assertThat(stranger.targetType()).isNull();
        assertThat(stranger.message()).isEqualTo(NotificationResponse.RESTRICTED_MESSAGE);
    }

    @Test
    void privacyNarrowedAfterCreationRestrictsTheExistingNotification() {
        readablePosts.add("post-1:bob");
        Notification stored = tag("n1", "bob", "alice", "post-1");
        assertThat(listFor("bob", stored).get(0).restricted()).isFalse();

        readablePosts.remove("post-1:bob"); // alice changed the post from PUBLIC to FRIENDS
        assertThat(listFor("bob", stored).get(0).restricted()).isTrue();
        assertThat(stored.getActorId()).as("stored document is untouched").isEqualTo("alice");
    }

    @Test
    void blockInEitherDirectionHidesTheNotificationFromListBadgeAndPush() {
        readablePosts.add("post-1:bob");
        Notification fromAlice = tag("n1", "bob", "alice", "post-1");
        Notification fromCarol = tag("n2", "bob", "carol", "post-1");
        blocks.add("bob:alice"); // bob blocked alice

        assertThat(listFor("bob", fromAlice, fromCarol)).extracting(NotificationResponse::id).containsExactly("n2");
        when(repository.countByRecipientIdAndReadFalse("bob")).thenReturn(2L);
        when(repository.findUnreadActorIds("bob")).thenReturn(List.of("alice", "carol"));
        when(repository.countByRecipientIdAndReadFalseAndActorIdInAndTypeNotIn(eq("bob"), eq(List.of("alice")), any()))
                .thenReturn(1L);
        assertThat(service.unreadCount("bob")).isEqualTo(1);

        blocks.clear();
        blocks.add("alice:bob"); // the other direction
        assertThat(listFor("bob", fromAlice)).isEmpty();
        service.createAndPushOnce("tag:post-1:bob", "bob", "alice", NotificationType.TAG, "POST", "post-1",
                "Someone tagged you in a post", NOW);
        verify(messaging, never()).convertAndSendToUser(eq("bob"), eq(NotificationService.QUEUE), any());
    }

    @Test
    void failedChecksFailClosed() {
        postServiceDown = true;
        NotificationResponse view = listFor("bob", tag("n1", "bob", "alice", "post-1")).get(0);
        assertThat(view.restricted()).isTrue();
        assertThat(view.actorId()).isNull();

        postServiceDown = false;
        readablePosts.add("post-1:bob");
        userServiceDown = true;
        Notification follow = Notification.builder().id("n2").recipientId("bob").actorId("alice")
                .type(NotificationType.FOLLOW).targetType("USER").targetId("alice").message("m").createdAt(NOW).build();
        NotificationResponse followView = listFor("bob", follow).get(0);
        assertThat(followView.restricted()).isTrue();
        assertThat(followView.actorId()).isNull();
    }

    @Test
    void ownerSeesNotificationsAboutTheirOwnPostAndChecksAreMemoizedPerPage() {
        readablePosts.add("own-post:bob");
        Notification c1 = Notification.builder().id("c1").recipientId("bob").actorId("alice").type(NotificationType.COMMENT)
                .targetType("POST").targetId("own-post").message("Someone commented on your post").createdAt(NOW).build();
        Notification c2 = Notification.builder().id("c2").recipientId("bob").actorId("carol").type(NotificationType.REACTION)
                .targetType("POST").targetId("own-post").message("Someone reacted to your post").createdAt(NOW).build();

        assertThat(listFor("bob", c1, c2)).allMatch(view -> !view.restricted());
        assertThat(postChecks.get()).isEqualTo(1);
    }

    @Test
    void systemNotificationsAboutOwnProposalAreShownWithoutContentChecks() {
        postServiceDown = true;
        userServiceDown = true;
        Notification discarded = Notification.builder().id("d").recipientId("bob").actorId("admin")
                .type(NotificationType.POST_DISCARDED).targetType("POST").targetId("pending").message("m").createdAt(NOW).build();

        NotificationResponse view = listFor("bob", discarded).get(0);
        assertThat(view.restricted()).isFalse();
        assertThat(view.targetId()).isEqualTo("pending");
    }

    // ---- AC2: one notification per business event ----

    @Test
    void redeliveredEventKeepsOneNotificationAndItsReadFlag() {
        Notification existing = tag("tag:post-1:bob", "bob", "alice", "post-1");
        existing.setRead(true);
        readablePosts.add("post-1:bob");
        when(repository.insert(any(Notification.class))).thenThrow(new DuplicateKeyException("duplicate"));
        when(repository.findById("tag:post-1:bob")).thenReturn(Optional.of(existing));

        Notification result = service.createAndPushOnce("tag:post-1:bob", "bob", "alice", NotificationType.TAG,
                "POST", "post-1", "Someone tagged you in a post", NOW);

        assertThat(result).isSameAs(existing);
        assertThat(result.isRead()).isTrue();
        verify(repository, never()).save(any());
    }

    @Test
    void discardedPostNotificationUsesEventIdAndIncludesCooldownDate() {
        var event = new PostDiscardedEvent("event", "post", "proposal", "author", "admin",
                "REVIEW_COOLDOWN", "Cooldown", NOW.plusSeconds(86400), 2, NOW);
        Notification saved = service.notifyPostDiscarded(event);
        assertThat(saved.getId()).isEqualTo("post-discarded:event");
        assertThat(saved.getMessage()).contains("2026-11-29T00:00:00Z");
        ArgumentCaptor<NotificationResponse> pushed = ArgumentCaptor.forClass(NotificationResponse.class);
        verify(messaging).convertAndSendToUser(eq("author"), eq(NotificationService.QUEUE), pushed.capture());
        assertThat(pushed.getValue().id()).isEqualTo("post-discarded:event");
    }

    @Test
    void proposalDecisionAndPublishedPendingPostNotifyTheirRecipient() {
        Notification approved = service.notifyPlaceModeration(new PlaceModerationEvent("e1", PlaceModerationEvent.PROPOSAL_DECIDED,
                "proposer", "admin", "PLACE", "place-1", "APPROVED", null, NOW));
        Notification rejected = service.notifyPlaceModeration(new PlaceModerationEvent("e2", PlaceModerationEvent.PROPOSAL_DECIDED,
                "proposer", "admin", "PROPOSAL", "proposal-2", "REJECTED", "Trùng địa điểm", NOW));
        Notification published = service.notifyPlaceModeration(new PlaceModerationEvent("e3", PlaceModerationEvent.PENDING_POST_PUBLISHED,
                "author", "admin", "POST", "post-3", "APPROVED", null, NOW));

        assertThat(approved.getId()).isEqualTo("place-moderation:e1");
        assertThat(approved.getType()).isEqualTo(NotificationType.PLACE_PROPOSAL);
        assertThat(approved.getTargetId()).isEqualTo("place-1");
        assertThat(approved.getMessage()).isEqualTo("Đề xuất địa điểm của bạn đã được duyệt");
        assertThat(rejected.getMessage()).isEqualTo("Đề xuất địa điểm của bạn bị từ chối: Trùng địa điểm");
        assertThat(published.getType()).isEqualTo(NotificationType.PENDING_POST);
        assertThat(published.getRecipientId()).isEqualTo("author");
        assertThat(published.getTargetType()).isEqualTo("POST");
        verify(messaging).convertAndSendToUser(eq("author"), eq(NotificationService.QUEUE), any());
    }

    @Test
    void placeRecommendationLinksToPlaceWithoutAnAuthorAndDeduplicatesRedelivery() {
        var event = new PlaceRecommendationEvent("e1", "minh", "quiet-cafe", "Cà phê Lặng",
                "được khen yên tĩnh", NOW);
        Notification saved = service.notifyPlaceRecommendation(event);
        assertThat(saved.getId()).isEqualTo("place-recommendation:e1");
        assertThat(saved.getRecipientId()).isEqualTo("minh");
        assertThat(saved.getActorId()).isNull();
        assertThat(saved.getType()).isEqualTo(NotificationType.PLACE_RECOMMENDATION);
        assertThat(saved.getTargetType()).isEqualTo("PLACE");
        assertThat(saved.getTargetId()).isEqualTo("quiet-cafe");
        assertThat(saved.getMessage()).isEqualTo("Quán mới hợp gu bạn: Cà phê Lặng · được khen yên tĩnh");
        assertThat(saved.getCreatedAt()).isEqualTo(NOW);
        verify(messaging).convertAndSendToUser(eq("minh"), eq(NotificationService.QUEUE),
                eq(NotificationResponse.full(saved)));

        saved.setRead(true);
        when(repository.insert(any(Notification.class))).thenThrow(new DuplicateKeyException("duplicate"));
        when(repository.findById(saved.getId())).thenReturn(Optional.of(saved));
        assertThat(service.notifyPlaceRecommendation(event)).isSameAs(saved);
        assertThat(saved.isRead()).isTrue();
    }
}
