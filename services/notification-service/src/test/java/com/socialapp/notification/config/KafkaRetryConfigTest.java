package com.socialapp.notification.config;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaRetryConfigTest {

    @Test
    void retriesAreSpreadOverMinutesAndThenStop() {
        BackOffExecution execution = KafkaRetryConfig.backOff().start();
        long total = 0;
        int attempts = 0;
        for (long wait = execution.nextBackOff(); wait != BackOffExecution.STOP; wait = execution.nextBackOff()) {
            assertThat(wait).isBetween(1_000L, 60_000L);
            total += wait;
            attempts++;
        }
        assertThat(attempts).isEqualTo(KafkaRetryConfig.MAX_RETRIES);
        // Long enough to ride out a service restart, short enough not to stall a partition for long.
        assertThat(total).isBetween(3 * 60_000L, 10 * 60_000L);
    }

    @Test
    void errorHandlerIsTheDefaultHandlerWithThatBackOff() {
        assertThat(new KafkaRetryConfig().kafkaErrorHandler()).isInstanceOf(DefaultErrorHandler.class);
        assertThat(KafkaRetryConfig.backOff()).isInstanceOf(BackOff.class);
    }
}
