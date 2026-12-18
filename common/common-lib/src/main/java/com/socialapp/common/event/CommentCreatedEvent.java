package com.socialapp.common.event;

import java.time.Instant;

public record CommentCreatedEvent(String commentId, String targetType, String targetId, String authorId,
                                   String targetOwnerId, String parentCommentId, String parentAuthorId,
                                   Instant occurredAt) {
    public CommentCreatedEvent(String commentId, String targetType, String targetId, String authorId,
                               String targetOwnerId, String parentCommentId, Instant occurredAt) {
        this(commentId, targetType, targetId, authorId, targetOwnerId, parentCommentId, null, occurredAt);
    }
}
