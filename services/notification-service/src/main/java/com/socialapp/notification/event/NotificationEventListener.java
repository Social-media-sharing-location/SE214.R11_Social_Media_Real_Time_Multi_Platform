package com.socialapp.notification.event;

import com.socialapp.common.event.ChatRequestEvent;
import com.socialapp.common.event.CommentCreatedEvent;
import com.socialapp.common.event.FollowEvent;
import com.socialapp.common.event.FriendRequestEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.MessageEvent;
import com.socialapp.common.event.PlaceModerationEvent;
import com.socialapp.common.event.PlaceRecommendationEvent;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.common.event.PostTaggedEvent;
import com.socialapp.common.event.ReactionEvent;
import com.socialapp.notification.document.NotificationType;
import com.socialapp.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.time.Instant;

/**
 * Turns business events into notifications. Every event is only published after its change
 * committed, and each notification id is derived from the event itself, so a redelivered event
 * (Kafka is at-least-once) never creates a duplicate.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private static final int MESSAGE_PREVIEW_MAX_LENGTH = 60;
    private static final Method COMMENT_PARENT_AUTHOR_ACCESSOR = findParentAuthorAccessor();

    private final NotificationService notificationService;

    @KafkaListener(topics = KafkaTopics.POST_DISCARDED, groupId = "${spring.kafka.consumer.group-id}")
    public void onPostDiscarded(PostDiscardedEvent event) {
        notificationService.notifyPostDiscarded(event);
    }

    @KafkaListener(topics = KafkaTopics.PLACE_MODERATION, groupId = "${spring.kafka.consumer.group-id}")
    public void onPlaceModeration(PlaceModerationEvent event) {
        if (isBlank(event.eventId()) || isBlank(event.recipientId())) {
            return;
        }
        notificationService.notifyPlaceModeration(event);
    }

    @KafkaListener(topics = KafkaTopics.PLACE_RECOMMENDATION, groupId = "${spring.kafka.consumer.group-id}")
    public void onPlaceRecommendation(PlaceRecommendationEvent event) {
        if (isBlank(event.eventId()) || isBlank(event.recipientId()) || isBlank(event.placeId())
                || isBlank(event.placeName()) || isBlank(event.reason())) {
            return;
        }
        notificationService.notifyPlaceRecommendation(event);
    }

    @KafkaListener(topics = KafkaTopics.FRIEND_REQUEST, groupId = "${spring.kafka.consumer.group-id}")
    public void onFriendRequest(FriendRequestEvent event) {
        String id = "friend-request:" + event.requesterId() + ":" + event.targetUserId() + ":" + event.status()
                + ":" + epoch(event.occurredAt());
        if ("PENDING".equals(event.status())) {
            notificationService.createAndPushOnce(id, event.targetUserId(), event.requesterId(),
                    NotificationType.FRIEND_REQUEST, null, null, "Someone sent you a friend request", event.occurredAt());
        } else if ("ACCEPTED".equals(event.status())) {
            // C-06: set targetType=USER & targetId=actorId so clicking routes to the new friend's profile.
            notificationService.createAndPushOnce(id, event.requesterId(), event.targetUserId(),
                    NotificationType.FRIEND_REQUEST, "USER", event.targetUserId(),
                    "Your friend request was accepted", event.occurredAt());
        }
    }

    @KafkaListener(topics = KafkaTopics.COMMENT_CREATED, groupId = "${spring.kafka.consumer.group-id}")
    public void onCommentCreated(CommentCreatedEvent event) {
        if ("POST".equalsIgnoreCase(event.targetType()) && !isBlank(event.commentId()) && !isBlank(event.targetId())) {
            notificationService.rememberCommentPost(event.commentId(), event.targetId());
        }
        if (!event.authorId().equals(event.targetOwnerId())) {
            notificationService.createAndPushOnce("comment:" + event.commentId(), event.targetOwnerId(), event.authorId(),
                    NotificationType.COMMENT, event.targetType(), event.targetId(),
                    "Someone commented on your " + event.targetType().toLowerCase(), event.occurredAt());
        }
        notifyCommentReply(event, resolveParentAuthorId(event));
    }

    /**
     * C-08: notifies the parent comment's author when someone replies to their comment,
     * avoiding self-notification and avoiding duplicate notification when the parent author
     * is already the post owner ({@code targetOwnerId}).
     */
    void notifyCommentReply(CommentCreatedEvent event, String parentAuthorId) {
        if (event == null || isBlank(parentAuthorId)
                || parentAuthorId.equals(event.authorId())
                || parentAuthorId.equals(event.targetOwnerId())) {
            return;
        }
        notificationService.createAndPushOnce(
                "comment-reply:" + event.commentId() + ":" + parentAuthorId,
                parentAuthorId,
                event.authorId(),
                NotificationType.COMMENT,
                event.targetType(),
                event.targetId(),
                "Someone replied to your comment",
                event.occurredAt());
    }

    @KafkaListener(topics = KafkaTopics.REACTION, groupId = "${spring.kafka.consumer.group-id}")
    public void onReaction(ReactionEvent event) {
        if (event.removed() || event.userId().equals(event.targetOwnerId())) {
            return;
        }
        String resolvedTargetType = event.targetType();
        String resolvedTargetId = event.targetId();
        if ("COMMENT".equalsIgnoreCase(event.targetType())) {
            var parentPostId = notificationService.findPostIdForComment(event.targetId());
            if (parentPostId.isPresent()) {
                resolvedTargetType = "POST";
                resolvedTargetId = parentPostId.get();
            }
        }
        notificationService.createAndPushOnce("reaction:" + event.reactionId(), event.targetOwnerId(), event.userId(),
                NotificationType.REACTION, resolvedTargetType, resolvedTargetId,
                "Someone reacted to your " + event.targetType().toLowerCase(), event.occurredAt());
    }

    @KafkaListener(topics = KafkaTopics.MESSAGE, groupId = "${spring.kafka.consumer.group-id}")
    public void onMessage(MessageEvent event) {
        if (event == null || isBlank(event.recipientId()) || event.recipientId().equals(event.senderId())) {
            return;
        }
        String preview = event.preview();
        String truncated = (preview != null && preview.length() > MESSAGE_PREVIEW_MAX_LENGTH)
                ? preview.substring(0, MESSAGE_PREVIEW_MAX_LENGTH) + "..."
                : preview;
        // C-05: Fanpage conversations fan out one MessageEvent per active manager; scope _id by recipientId
        // so multiple managers receive independent notifications without colliding on DuplicateKeyException.
        String notificationId = isFanpageConversation(event.conversationId())
                ? "message:" + event.messageId() + ":" + event.recipientId()
                : "message:" + event.messageId();
        notificationService.createAndPushOnce(notificationId, event.recipientId(), event.senderId(),
                NotificationType.MESSAGE, "CONVERSATION", event.conversationId(), "New message: " + truncated,
                event.occurredAt());
    }

    @KafkaListener(topics = KafkaTopics.POST_TAGGED, groupId = "${spring.kafka.consumer.group-id}")
    public void onPostTagged(PostTaggedEvent event) {
        if (event.authorId().equals(event.taggedUserId())) {
            return;
        }
        notificationService.createAndPushOnce("tag:" + event.postId() + ":" + event.taggedUserId(),
                event.taggedUserId(), event.authorId(), NotificationType.TAG,
                "POST", event.postId(), "Someone tagged you in a post", event.occurredAt());
    }

    /** Only published on an explicit follow — see FollowService — so there's no unfollow counterpart to filter out here. */
    @KafkaListener(topics = KafkaTopics.FOLLOW, groupId = "${spring.kafka.consumer.group-id}")
    public void onFollow(FollowEvent event) {
        notificationService.createAndPushOnce("follow:" + event.followerId() + ":" + event.followeeId() + ":"
                        + epoch(event.occurredAt()), event.followeeId(), event.followerId(), NotificationType.FOLLOW,
                "USER", event.followerId(), "Someone started following you", event.occurredAt());
    }

    /**
     * SE214-44: chat request notifications. A Fanpage request never exposes the personal account of
     * the manager who sent it ({@code actorId = null}) and never notifies the original manager on
     * accept — only the current Fanpage managers listed in {@code notifyUserIds} are notified.
     */
    @KafkaListener(topics = KafkaTopics.CHAT_REQUEST, groupId = "${spring.kafka.consumer.group-id}")
    public void onChatRequest(ChatRequestEvent event) {
        if (event == null || isBlank(event.eventId())) {
            return;
        }
        String id = "chat-request:" + event.eventId();
        boolean fromFanpage = !isBlank(event.fanpageId());
        if ("PENDING".equals(event.status()) && !isBlank(event.recipientId())) {
            notificationService.createAndPushOnce(
                    id,
                    event.recipientId(),
                    fromFanpage ? null : event.senderId(),
                    NotificationType.CHAT_REQUEST,
                    "CHAT_REQUEST",
                    event.requestId(),
                    fromFanpage ? "Một Fanpage muốn nhắn tin với bạn" : "Bạn có một yêu cầu nhắn tin mới",
                    event.occurredAt());
        } else if ("ACCEPTED".equals(event.status())) {
            if (fromFanpage) {
                if (event.notifyUserIds() == null || event.notifyUserIds().isEmpty()) {
                    return;
                }
                java.util.Set<String> managers = new java.util.LinkedHashSet<>();
                for (String managerId : event.notifyUserIds()) {
                    if (!isBlank(managerId)) {
                        managers.add(managerId.trim());
                    }
                }
                for (String managerId : managers) {
                    notificationService.createAndPushOnce(
                            id + ":" + managerId,
                            managerId,
                            event.recipientId(),
                            NotificationType.CHAT_REQUEST_ACCEPTED,
                            "CONVERSATION",
                            event.conversationId(),
                            "Yêu cầu nhắn tin của Fanpage đã được chấp nhận",
                            event.occurredAt());
                }
            } else if (!isBlank(event.senderId())) {
                notificationService.createAndPushOnce(
                        id,
                        event.senderId(),
                        event.recipientId(),
                        NotificationType.CHAT_REQUEST_ACCEPTED,
                        "CONVERSATION",
                        event.conversationId(),
                        "Yêu cầu nhắn tin của bạn đã được chấp nhận",
                        event.occurredAt());
            }
        }
    }

    private static boolean isFanpageConversation(String conversationId) {
        return conversationId != null && conversationId.startsWith("dm-page:");
    }

    private static Method findParentAuthorAccessor() {
        try {
            return CommentCreatedEvent.class.getMethod("parentAuthorId");
        } catch (NoSuchMethodException absent) {
            return null;
        }
    }

    private static String resolveParentAuthorId(CommentCreatedEvent event) {
        if (event == null || COMMENT_PARENT_AUTHOR_ACCESSOR == null) {
            return null;
        }
        try {
            Object value = COMMENT_PARENT_AUTHOR_ACCESSOR.invoke(event);
            return value instanceof String s && !s.isBlank() ? s : null;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Events without a timestamp are legacy; they still get a stable id for their payload. */
    private static String epoch(Instant occurredAt) {
        return occurredAt == null ? "legacy" : Long.toString(occurredAt.toEpochMilli());
    }
}
