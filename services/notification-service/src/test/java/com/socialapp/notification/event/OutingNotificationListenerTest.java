package com.socialapp.notification.event;

import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.OutingEvent;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.service.NotificationService;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.kafka.support.serializer.JsonDeserializer;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OutingNotificationListenerTest {
    @ParameterizedTest
    @ValueSource(strings = {"invited", "voting_opened", "finalized"})
    void routesPythonEventsToMemberInbox(String kind) {
        var service = mock(NotificationService.class);
        var headers = new RecordHeaders().add("__TypeId__", OutingEvent.class.getName().getBytes(StandardCharsets.UTF_8));
        byte[] json = """
                {"eventId":"e1","recipientId":"linh","outingId":"g1","actorId":"minh",
                 "kind":"%s","occurredAt":"2026-12-11T05:00:00Z"}
                """.formatted(kind).getBytes(StandardCharsets.UTF_8);
        try (var decoder = new JsonDeserializer<OutingEvent>()) {
            decoder.addTrustedPackages("com.socialapp.common.event");
            new OutingNotificationListener(service).onOuting(decoder.deserialize(KafkaTopics.OUTING, headers, json));
        }
        verify(service).createAndPushOnce(eq("outing:linh:e1"), eq("linh"), eq("minh"),
                eq(NotificationType.OUTING), eq("OUTING"), eq("g1"), contains(""),
                eq(Instant.parse("2026-12-11T05:00:00Z")));
    }
}
