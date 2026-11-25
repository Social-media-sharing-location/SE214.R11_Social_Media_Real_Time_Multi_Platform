package com.socialapp.user.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs an action only once the surrounding transaction has committed, so a rolled-back
 * follow or friend request never produces an event (and therefore never a notification).
 * Without an active transaction the action runs immediately.
 * <p>
 * The change is already saved when the action runs, so a failing send (Kafka unreachable) is
 * logged instead of turning a successful request into an error the client would retry.
 */
@Slf4j
final class AfterCommit {
    private AfterCommit() {
    }

    static void run(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runSafely(action);
                }
            });
        } else {
            runSafely(action);
        }
    }

    private static void runSafely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            log.error("Event for a committed change could not be sent", failure);
        }
    }
}
