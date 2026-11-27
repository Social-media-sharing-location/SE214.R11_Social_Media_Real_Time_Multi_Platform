package com.socialapp.user.service;

import com.socialapp.common.event.KafkaTopics;
import com.socialapp.user.entity.Friendship;
import com.socialapp.user.repository.BlockRepository;
import com.socialapp.user.repository.FollowRepository;
import com.socialapp.user.repository.FriendshipRepository;
import com.socialapp.user.repository.UserProfileRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Follow and friend-request events feed notifications, so they may only leave the service
 * once the database change has really committed: a rolled-back transaction notifies nobody.
 */
class RelationshipEventAfterCommitTest {

    private final KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
    private final FollowRepository follows = mock(FollowRepository.class);
    private final BlockRepository blocks = mock(BlockRepository.class);
    private final FriendshipRepository friendships = mock(FriendshipRepository.class);
    private final UserProfileRepository profiles = mock(UserProfileRepository.class);

    @BeforeEach
    void openTransaction() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void closeTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void finish(int status) {
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (status == TransactionSynchronization.STATUS_COMMITTED) synchronization.afterCommit();
            synchronization.afterCompletion(status);
        }
    }

    @Test
    void followEventIsSentOnlyAfterCommit() {
        new FollowService(follows, blocks, kafka).follow("alice", "bob");
        verify(kafka, never()).send(any(String.class), any());

        finish(TransactionSynchronization.STATUS_COMMITTED);
        verify(kafka).send(eq(KafkaTopics.FOLLOW), any());
    }

    @Test
    void sendFailureAfterCommitDoesNotFailTheSavedFollow() {
        when(kafka.send(eq(KafkaTopics.FOLLOW), any())).thenThrow(new IllegalStateException("Kafka unreachable"));
        new FollowService(follows, blocks, kafka).follow("alice", "bob");

        finish(TransactionSynchronization.STATUS_COMMITTED); // must not throw
        verify(follows).save(any());
        verify(kafka).send(eq(KafkaTopics.FOLLOW), any());
    }

    @Test
    void rolledBackFollowSendsNothing() {
        new FollowService(follows, blocks, kafka).follow("alice", "bob");

        finish(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(kafka, never()).send(any(String.class), any());
    }

    @Test
    void rolledBackFriendRequestSendsNothingAndCommittedOneIsSent() {
        when(friendships.findAnyBetween("alice", "bob")).thenReturn(Optional.empty());
        when(friendships.save(any(Friendship.class))).thenAnswer(call -> call.getArgument(0));
        FriendshipService service = new FriendshipService(friendships, blocks, profiles, kafka,
                new FollowService(follows, blocks, kafka));

        service.sendFriendRequest("alice", "bob");
        finish(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(kafka, never()).send(any(String.class), any());

        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.initSynchronization();
        service.sendFriendRequest("alice", "bob");
        finish(TransactionSynchronization.STATUS_COMMITTED);
        verify(kafka).send(eq(KafkaTopics.FRIEND_REQUEST), any());
    }
}
