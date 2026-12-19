package com.socialapp.user.service;

import com.socialapp.common.event.FollowEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.user.dto.FollowStatusResponse;
import com.socialapp.user.entity.Follow;
import com.socialapp.user.repository.FollowRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for FollowService — a follow graph deliberately kept separate
 * from Friendship: follow/unfollow can happen independently of friend
 * status, only follow (not unfollow) publishes a Kafka event, and
 * autoFollowBothDirections (called from FriendshipService.accept) is
 * idempotent and silent.
 */
@ExtendWith(MockitoExtension.class)
class FollowServiceTest {

    @Mock
    private FollowRepository followRepository;
    @Mock
    private com.socialapp.user.repository.BlockRepository blockRepository;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private FollowService followService;

    @BeforeEach
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        followService = new FollowService(followRepository, blockRepository, kafkaTemplate);
    }

    @Test
    void follow_newFollow_savesAndPublishesEvent() {
        when(followRepository.existsByFollowerIdAndFolloweeId("user-1", "user-2")).thenReturn(false);

        followService.follow("user-1", "user-2");

        verify(followRepository).save(any(Follow.class));
        ArgumentCaptor<FollowEvent> captor = ArgumentCaptor.forClass(FollowEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.FOLLOW), captor.capture());
        assertThat(captor.getValue().followerId()).isEqualTo("user-1");
        assertThat(captor.getValue().followeeId()).isEqualTo("user-2");
    }

    @Test
    void follow_alreadyFollowing_isIdempotent_noSaveNoEvent() {
        when(followRepository.existsByFollowerIdAndFolloweeId("user-1", "user-2")).thenReturn(true);

        followService.follow("user-1", "user-2");

        verify(followRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(String.class), any());
    }

    @Test
    void follow_self_throwsConflict() {
        assertThatThrownBy(() -> followService.follow("user-1", "user-1"))
                .isInstanceOf(ConflictException.class);
        verify(followRepository, never()).save(any());
    }

    @Test
    void follow_notAuthenticated_throwsUnauthorized() {
        assertThatThrownBy(() -> followService.follow(null, "user-2"))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void unfollow_existingFollow_deletesAndPublishesUnfollowTopicOnly() {
        Follow existing = Follow.builder().id("f-1").followerId("user-1").followeeId("user-2").build();
        when(followRepository.findByFollowerIdAndFolloweeId("user-1", "user-2"))
                .thenReturn(java.util.Optional.of(existing));

        followService.unfollow("user-1", "user-2");

        verify(followRepository).delete(existing);
        ArgumentCaptor<FollowEvent> captor = ArgumentCaptor.forClass(FollowEvent.class);
        verify(kafkaTemplate).send(eq(FollowService.UNFOLLOW_TOPIC), captor.capture());
        assertThat(captor.getValue().followerId()).isEqualTo("user-1");
        assertThat(captor.getValue().followeeId()).isEqualTo("user-2");
        verify(kafkaTemplate, never()).send(eq(KafkaTopics.FOLLOW), any());
    }

    @Test
    void unfollow_notFollowing_isNoOp() {
        when(followRepository.findByFollowerIdAndFolloweeId("user-1", "user-2"))
                .thenReturn(java.util.Optional.empty());

        followService.unfollow("user-1", "user-2");

        verify(followRepository, never()).delete(any(Follow.class));
        verify(kafkaTemplate, never()).send(any(String.class), any());
    }

    @Test
    void status_reflectsFollowingFlagAndCounts() {
        when(followRepository.existsByFollowerIdAndFolloweeId("user-1", "user-2")).thenReturn(true);
        when(followRepository.countByFolloweeId("user-2")).thenReturn(5L);
        when(followRepository.countByFollowerId("user-2")).thenReturn(3L);

        FollowStatusResponse status = followService.status("user-1", "user-2");

        assertThat(status.following()).isTrue();
        assertThat(status.followerCount()).isEqualTo(5L);
        assertThat(status.followingCount()).isEqualTo(3L);
    }

    @Test
    void status_anonymousCaller_followingIsFalseWithoutQuerying() {
        when(followRepository.countByFolloweeId("user-2")).thenReturn(0L);
        when(followRepository.countByFollowerId("user-2")).thenReturn(0L);

        FollowStatusResponse status = followService.status(null, "user-2");

        assertThat(status.following()).isFalse();
        verify(followRepository, never()).existsByFollowerIdAndFolloweeId(any(), any());
    }

    @Test
    void autoFollowBothDirections_createsBothMissingFollowsAndEmitsBackfillEvents() {
        when(followRepository.existsByFollowerIdAndFolloweeId("user-1", "user-2")).thenReturn(false);
        when(followRepository.existsByFollowerIdAndFolloweeId("user-2", "user-1")).thenReturn(false);

        followService.autoFollowBothDirections("user-1", "user-2");

        verify(followRepository, org.mockito.Mockito.times(2)).save(any(Follow.class));
        ArgumentCaptor<FollowEvent> captor = ArgumentCaptor.forClass(FollowEvent.class);
        verify(kafkaTemplate, org.mockito.Mockito.times(2)).send(eq(KafkaTopics.FOLLOW), captor.capture());
        assertThat(captor.getAllValues()).extracting(e -> e.followerId() + "->" + e.followeeId())
                .containsExactlyInAnyOrder("user-1->user-2", "user-2->user-1");
    }

    @Test
    void autoFollowBothDirections_oneDirectionAlreadyExists_onlyCreatesAndEmitsMissingOne() {
        when(followRepository.existsByFollowerIdAndFolloweeId("user-1", "user-2")).thenReturn(true);
        when(followRepository.existsByFollowerIdAndFolloweeId("user-2", "user-1")).thenReturn(false);

        followService.autoFollowBothDirections("user-1", "user-2");

        verify(followRepository, org.mockito.Mockito.times(1)).save(any(Follow.class));
        ArgumentCaptor<FollowEvent> captor = ArgumentCaptor.forClass(FollowEvent.class);
        verify(kafkaTemplate, org.mockito.Mockito.times(1)).send(eq(KafkaTopics.FOLLOW), captor.capture());
        assertThat(captor.getValue().followerId()).isEqualTo("user-2");
        assertThat(captor.getValue().followeeId()).isEqualTo("user-1");
    }

    @Test
    void follow_whenBlockExistsEitherWay_isRejectedWithoutRowOrEvent() {
        when(followRepository.existsByFollowerIdAndFolloweeId("user-1", "user-2")).thenReturn(false);
        when(blockRepository.existsEitherDirection("user-1", "user-2")).thenReturn(true);

        assertThatThrownBy(() -> followService.follow("user-1", "user-2")).isInstanceOf(ConflictException.class);

        verify(followRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(String.class), any());
    }

    @Test
    void followerIds_excludesUsersOnEitherSideOfABlock() {
        com.socialapp.user.entity.Block authorBlocked = com.socialapp.user.entity.Block.builder()
                .blockerId("author").blockedId("blocked-by-author").build();
        com.socialapp.user.entity.Block blockedAuthor = com.socialapp.user.entity.Block.builder()
                .blockerId("blocker-of-author").blockedId("author").build();
        when(blockRepository.findByBlockerIdOrBlockedId("author", "author"))
                .thenReturn(java.util.List.of(authorBlocked, blockedAuthor));
        when(followRepository.findAllByFolloweeId("author")).thenReturn(java.util.List.of(
                Follow.builder().followerId("follower").followeeId("author").build(),
                Follow.builder().followerId("blocked-by-author").followeeId("author").build(),
                Follow.builder().followerId("blocker-of-author").followeeId("author").build()));

        assertThat(followService.followerIds("author")).containsExactly("follower");
    }

    @Test
    void followerIds_noFollowers_isEmpty() {
        when(followRepository.findAllByFolloweeId("author")).thenReturn(java.util.List.of());

        assertThat(followService.followerIds("author")).isEmpty();
    }

    @Test
    void listFollowing_returnsPaginatedProfilesExcludingBlocks() {
        com.socialapp.user.repository.UserProfileRepository profiles =
                org.mockito.Mockito.mock(com.socialapp.user.repository.UserProfileRepository.class);
        FollowService serviceWithProfiles = new FollowService(followRepository, blockRepository, profiles, kafkaTemplate);
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 10);
        Follow f1 = Follow.builder().followerId("user-1").followeeId("user-2").build();
        Follow f2 = Follow.builder().followerId("user-1").followeeId("user-3").build();
        org.mockito.ArgumentCaptor<org.springframework.data.domain.Pageable> pageableCaptor =
                org.mockito.ArgumentCaptor.forClass(org.springframework.data.domain.Pageable.class);
        when(followRepository.findActiveFollowing(eq("user-1"), pageableCaptor.capture()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(java.util.List.of(f1, f2), pageable, 2));
        com.socialapp.user.entity.UserProfile p2 = com.socialapp.user.entity.UserProfile.builder()
                .id("user-2").fullName("User Two").createdAt(java.time.Instant.now()).updatedAt(java.time.Instant.now()).build();
        com.socialapp.user.entity.UserProfile p3 = com.socialapp.user.entity.UserProfile.builder()
                .id("user-3").fullName("User Three").createdAt(java.time.Instant.now()).updatedAt(java.time.Instant.now()).build();
        when(profiles.findByIdIn(java.util.List.of("user-2", "user-3"))).thenReturn(java.util.List.of(p2, p3));

        var response = serviceWithProfiles.listFollowing("user-1", pageable);

        assertThat(pageableCaptor.getValue().getSort().getOrderFor("createdAt")).isNotNull();
        assertThat(response.content()).extracting(com.socialapp.user.dto.UserProfileResponse::id)
                .containsExactly("user-2", "user-3");
        assertThat(response.totalElements()).isEqualTo(2);
    }

    @Test
    void listFollowing_notAuthenticated_throwsUnauthorized() {
        assertThatThrownBy(() -> followService.listFollowing(null, org.springframework.data.domain.PageRequest.of(0, 10)))
                .isInstanceOf(UnauthorizedException.class);
    }
}
