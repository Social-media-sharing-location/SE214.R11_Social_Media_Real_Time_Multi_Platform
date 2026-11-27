package com.socialapp.notification.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.util.backoff.BackOff;

/**
 * Listeners rely on redelivery when a dependency is briefly down (WebSocket push after the insert,
 * post-service listing REVIEW authors). Spring Kafka's default retries ten times with no delay, which
 * gives up within a second while a service restarts; this spreads the retries over several minutes.
 * Notification ids are derived from the event, so every retry is safe. After the last attempt the
 * record is logged and skipped so one bad event cannot block the partition forever.
 */
@Slf4j
@Configuration
public class KafkaRetryConfig {

    static final int MAX_RETRIES = 10;

    static BackOff backOff() {
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(MAX_RETRIES);
        backOff.setInitialInterval(1_000);
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(60_000);
        return backOff;
    }

    @Bean
    public CommonErrorHandler kafkaErrorHandler() {
        return new DefaultErrorHandler((record, failure) -> log.error(
                "Notification event skipped after {} retries: topic={} partition={} offset={}",
                MAX_RETRIES, record.topic(), record.partition(), record.offset(), failure), backOff());
    }
}
