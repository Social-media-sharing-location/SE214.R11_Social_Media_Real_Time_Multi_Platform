package com.socialapp.notification.event;

import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.OutingEvent;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@RequiredArgsConstructor
public class OutingNotificationListener {
    private final NotificationService notifications;

    @KafkaListener(topics = KafkaTopics.OUTING, groupId = "${spring.kafka.consumer.group-id}")
    public void onOuting(OutingEvent event) {
        if (!StringUtils.hasText(event.eventId()) || !StringUtils.hasText(event.outingId())
                || !StringUtils.hasText(event.recipientId()) || !StringUtils.hasText(event.actorId())
                || event.kind() == null) return;
        String message = switch (event.kind()) {
            case "invited" -> "Bạn được mời chọn quán cùng nhóm.";
            case "voting_opened" -> "Nhóm đã mở bình chọn. Bạn đi được những quán nào?";
            case "finalized" -> "Nhóm đã chốt quán. Mở để xem địa điểm và chỉ đường.";
            default -> null;
        };
        // Keep private venue and preference details behind the outing's membership check.
        if (message != null) {
            notifications.createAndPushOnce("outing:" + event.recipientId() + ":" + event.eventId(),
                    event.recipientId(), event.actorId(), NotificationType.OUTING, "OUTING",
                    event.outingId(), message, event.occurredAt());
        }
    }
}
