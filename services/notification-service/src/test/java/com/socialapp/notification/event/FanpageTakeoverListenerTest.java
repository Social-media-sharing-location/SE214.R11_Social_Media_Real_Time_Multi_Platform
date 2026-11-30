package com.socialapp.notification.event;

import com.socialapp.common.event.FanpagePlaceVerifiedEvent;
import com.socialapp.notification.client.CommentReadAccessClient;
import com.socialapp.notification.client.PlaceReviewAuthorsClient;
import com.socialapp.notification.client.PostReadAccessClient;
import com.socialapp.notification.client.UserRelationshipClient;
import com.socialapp.notification.document.Notification;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.dto.NotificationResponse;
import com.socialapp.notification.repository.NotificationRepository;
import com.socialapp.notification.service.NotificationAccessPolicy;
import com.socialapp.notification.service.NotificationService;
import com.socialapp.notification.service.TestAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** SE214-66: REVIEW authors of a Place are told once when an Official Fanpage takes it over. */
class FanpageTakeoverListenerTest {

    private static final Instant VERIFIED_AT = Instant.parse("2026-12-01T03:00:00Z");

    private NotificationRepository repository;
    private SimpMessagingTemplate messaging;
    private PlaceReviewAuthorsClient authors;
    private FanpageTakeoverListener listener;

    @BeforeEach
    void setUp() {
        repository = mock(NotificationRepository.class);
        messaging = mock(SimpMessagingTemplate.class);
        authors = mock(PlaceReviewAuthorsClient.class);
        listener = new FanpageTakeoverListener(authors,
                new NotificationService(repository, messaging, TestAccess.allowAll()));
        when(repository.insert(any(Notification.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static FanpagePlaceVerifiedEvent event() {
        return new FanpagePlaceVerifiedEvent("verif-1", "page-1", "place-1", "admin", VERIFIED_AT);
    }

    @Test
    void everyAuthorWhoReviewedThePlaceBeforeTheTakeoverIsNotifiedOnce() {
        when(authors.reviewAuthors("place-1", "2026-12-01T03:00:00Z")).thenReturn(List.of("an", "binh"));

        listener.onFanpagePlaceVerified(event());

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository, times(2)).insert(saved.capture());
        assertThat(saved.getAllValues()).extracting(Notification::getId)
                .containsExactly("fanpage-takeover:verif-1:an", "fanpage-takeover:verif-1:binh");
        assertThat(saved.getAllValues()).allSatisfy(notification -> {
            assertThat(notification.getType()).isEqualTo(NotificationType.FANPAGE_TAKEOVER);
            assertThat(notification.getTargetType()).isEqualTo("PLACE");
            assertThat(notification.getTargetId()).isEqualTo("place-1");
            assertThat(notification.getActorId()).isNull();
            assertThat(notification.getCreatedAt()).isEqualTo(VERIFIED_AT);
            assertThat(notification.getMessage()).contains("vẫn thuộc về bạn");
        });
        ArgumentCaptor<NotificationResponse> pushed = ArgumentCaptor.forClass(NotificationResponse.class);
        verify(messaging).convertAndSendToUser(eq("an"), eq("/queue/notifications"), pushed.capture());
        assertThat(pushed.getValue().restricted()).isFalse();
        assertThat(pushed.getValue().targetId()).isEqualTo("place-1");
        verify(messaging).convertAndSendToUser(eq("binh"), eq("/queue/notifications"), any(NotificationResponse.class));
    }

    /** FANPAGE_TAKEOVER is a SYSTEM notification: the real policy must not fail closed when lookups fail. */
    @Test
    void takeoverStaysFullWithRealPolicyWhenPostAndUserServicesFail() {
        Answer<Object> down = call -> {
            throw new IllegalStateException("service unavailable");
        };
        NotificationAccessPolicy policy = new NotificationAccessPolicy(mock(PostReadAccessClient.class, down),
                mock(CommentReadAccessClient.class, down), mock(UserRelationshipClient.class, down));
        NotificationService service = new NotificationService(repository, messaging, policy);
        FanpageTakeoverListener realPolicyListener = new FanpageTakeoverListener(authors, service);
        when(authors.reviewAuthors("place-1", "2026-12-01T03:00:00Z")).thenReturn(List.of("an"));

        realPolicyListener.onFanpagePlaceVerified(event());

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository).insert(saved.capture());
        ArgumentCaptor<NotificationResponse> pushed = ArgumentCaptor.forClass(NotificationResponse.class);
        verify(messaging).convertAndSendToUser(eq("an"), eq("/queue/notifications"), pushed.capture());
        assertThat(pushed.getValue().restricted()).isFalse();
        assertThat(pushed.getValue().targetId()).isEqualTo("place-1");

        Pageable pageable = PageRequest.of(0, 20);
        when(repository.findByRecipientIdOrderByCreatedAtDesc("an", pageable))
                .thenReturn(new PageImpl<>(List.of(saved.getValue()), pageable, 1));
        NotificationResponse listed = service.getMyNotifications("an", pageable).getContent().get(0);
        assertThat(listed.restricted()).isFalse();
        assertThat(listed.targetId()).isEqualTo("place-1");
        assertThat(listed.message()).contains("vẫn thuộc về bạn");
    }

    @Test
    void redeliveredTakeoverDoesNotDuplicateNotifications() {
        when(authors.reviewAuthors("place-1", "2026-12-01T03:00:00Z")).thenReturn(List.of("an"));
        Notification existing = Notification.builder().id("fanpage-takeover:verif-1:an").recipientId("an")
                .type(NotificationType.FANPAGE_TAKEOVER).targetType("PLACE").targetId("place-1").read(true)
                .createdAt(VERIFIED_AT).build();

        listener.onFanpagePlaceVerified(event());
        when(repository.insert(any(Notification.class))).thenThrow(new DuplicateKeyException("duplicate"));
        when(repository.findById("fanpage-takeover:verif-1:an")).thenReturn(Optional.of(existing));
        listener.onFanpagePlaceVerified(event());

        verify(repository, times(2)).insert(any(Notification.class));
        verify(repository, never()).save(any());
        assertThat(existing.isRead()).isTrue();
    }

    @Test
    void placeWithoutEarlierReviewsNotifiesNobody() {
        when(authors.reviewAuthors("place-1", "2026-12-01T03:00:00Z")).thenReturn(List.of());

        listener.onFanpagePlaceVerified(event());

        verify(repository, never()).insert(any(Notification.class));
        verifyNoInteractions(messaging);
    }

    @Test
    void authorLookupFailurePropagatesSoKafkaRetriesTheEvent() {
        when(authors.reviewAuthors(any(), any())).thenThrow(new IllegalStateException("post-service unavailable"));

        assertThatThrownBy(() -> listener.onFanpagePlaceVerified(event())).isInstanceOf(IllegalStateException.class);
        verify(repository, never()).insert(any(Notification.class));
    }

    @Test
    void incompleteEventIsIgnored() {
        listener.onFanpagePlaceVerified(new FanpagePlaceVerifiedEvent(null, "page-1", "place-1", "admin", VERIFIED_AT));
        listener.onFanpagePlaceVerified(new FanpagePlaceVerifiedEvent("verif-1", "page-1", " ", "admin", VERIFIED_AT));
        listener.onFanpagePlaceVerified(new FanpagePlaceVerifiedEvent("verif-1", "page-1", "place-1", "admin", null));

        verifyNoInteractions(authors);
        verify(repository, never()).insert(any(Notification.class));
    }
}
