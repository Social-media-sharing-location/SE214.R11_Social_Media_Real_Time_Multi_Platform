package com.socialapp.post.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.PlaceModerationEvent;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.event.PostDiscardedEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.TimeUnit;

/**
 * At-least-once delivery. The legacy feed consumer deduplicates Post IDs; notification-service
 * deduplicates discarded/moderation events by their outbox {@code eventId}.
 */
@Component
public class PostOutboxPublisher {
    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, Object> kafka;
    private final ObjectMapper mapper;
    private final String table;

    public PostOutboxPublisher(JdbcTemplate jdbc, KafkaTemplate<String, Object> kafka, ObjectMapper mapper,
                               @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.mapper = mapper;
        this.table = "\"" + schema.replace("\"", "\"\"") + "\".post_outbox";
    }

    @Scheduled(fixedDelayString = "${post.outbox.delay-ms:5000}")
    @Transactional
    public void publish() throws Exception {
        var batch = jdbc.queryForList("select event_id,event_type,aggregate_id,payload::text as body from " + table
                + " where published_at is null and event_type in ('POST_CREATED','POST_DISCARDED','"
                + PlaceModerationEvent.PROPOSAL_DECIDED + "','" + PlaceModerationEvent.PENDING_POST_PUBLISHED
                + "') order by created_at,event_id limit 20 for update skip locked");
        for (var row : batch) {
            String type = (String) row.get("event_type");
            String body = (String) row.get("body");
            String topic;
            Object event;
            switch (type) {
                case "POST_DISCARDED" -> { topic = KafkaTopics.POST_DISCARDED; event = mapper.readValue(body, PostDiscardedEvent.class); }
                case "POST_CREATED" -> { topic = KafkaTopics.POST_CREATED; event = mapper.readValue(body, PostCreatedEvent.class); }
                default -> { topic = KafkaTopics.PLACE_MODERATION; event = mapper.readValue(body, PlaceModerationEvent.class); }
            }
            kafka.send(topic, (String) row.get("aggregate_id"), event).get(10, TimeUnit.SECONDS);
            jdbc.update("update " + table + " set published_at=current_timestamp where event_id=?", row.get("event_id"));
        }
    }
}
