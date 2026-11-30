package com.socialapp.notification.event;

import com.socialapp.common.event.FanpagePlaceVerifiedEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.notification.client.PlaceReviewAuthorsClient;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * BR-17/BR-19: when an Official Fanpage takes over a Place, every user who had already published a
 * REVIEW there is told once. Their REVIEWs keep their original author; nothing about them changes.
 * Only an approved verification publishes the event, so pending or rejected requests notify nobody.
 * If post-service cannot list the authors the exception propagates and Kafka redelivers the event;
 * ids derived from the verification and the author make that retry safe.
 */
@Component
@RequiredArgsConstructor
public class FanpageTakeoverListener {

    static final String MESSAGE = "Địa điểm bạn đã REVIEW vừa có Fanpage chính thức. "
            + "REVIEW trước đó của bạn vẫn thuộc về bạn và không bị thay đổi.";

    private final PlaceReviewAuthorsClient reviewAuthors;
    private final NotificationService notificationService;

    @KafkaListener(topics = KafkaTopics.FANPAGE_PLACE_VERIFIED, groupId = "${spring.kafka.consumer.group-id}")
    public void onFanpagePlaceVerified(FanpagePlaceVerifiedEvent event) {
        if (isBlank(event.verificationId()) || isBlank(event.placeId()) || event.verifiedAt() == null) {
            return;
        }
        List<String> authors = reviewAuthors.reviewAuthors(event.placeId(), event.verifiedAt().toString());
        if (authors == null) {
            return;
        }
        for (String author : authors) {
            if (isBlank(author)) continue;
            notificationService.createAndPushOnce("fanpage-takeover:" + event.verificationId() + ":" + author,
                    author, null, NotificationType.FANPAGE_TAKEOVER, "PLACE", event.placeId(), MESSAGE,
                    event.verifiedAt());
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
