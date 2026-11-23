package com.socialapp.user.service;

import com.socialapp.common.exception.ConflictException;
import com.socialapp.user.entity.Follow;
import com.socialapp.user.repository.BlockRepository;
import com.socialapp.user.repository.FollowRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SE214-64: a block in either direction rejects a new follow, even when the
 * follow endpoint is called directly. BlockRepository.existsEitherDirection is a
 * default method, so the mock is told to call it for real and only the
 * per-direction lookups are stubbed.
 */
@ExtendWith(MockitoExtension.class)
class FollowBlockEnforcementTest {

    @Mock
    private FollowRepository followRepository;
    @Mock
    private BlockRepository blockRepository;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private FollowService followService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        followService = new FollowService(followRepository, blockRepository, kafkaTemplate);
        when(blockRepository.existsEitherDirection(any(), any())).thenCallRealMethod();
    }

    @Test
    void follow_whenFollowerBlockedTarget_isRejectedWithoutRowOrEvent() {
        when(blockRepository.existsByBlockerIdAndBlockedId("user-1", "user-2")).thenReturn(true);

        assertThatThrownBy(() -> followService.follow("user-1", "user-2")).isInstanceOf(ConflictException.class);

        verify(followRepository, never()).save(any(Follow.class));
        verify(kafkaTemplate, never()).send(any(String.class), any());
    }

    @Test
    void follow_whenTargetBlockedFollower_isRejectedWithoutRowOrEvent() {
        when(blockRepository.existsByBlockerIdAndBlockedId("user-1", "user-2")).thenReturn(false);
        when(blockRepository.existsByBlockerIdAndBlockedId("user-2", "user-1")).thenReturn(true);

        assertThatThrownBy(() -> followService.follow("user-1", "user-2")).isInstanceOf(ConflictException.class);

        verify(followRepository, never()).save(any(Follow.class));
        verify(kafkaTemplate, never()).send(any(String.class), any());
    }

    @Test
    void follow_withoutBlock_stillSaves() {
        followService.follow("user-1", "user-2");

        verify(followRepository).save(any(Follow.class));
    }
}
