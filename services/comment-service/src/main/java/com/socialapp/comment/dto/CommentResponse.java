package com.socialapp.comment.dto;

import com.socialapp.comment.entity.Comment;
import com.socialapp.common.enums.TargetType;

import java.time.Instant;

/**
 * Public comment payload. The target owner ID is deliberately left out: for a REVIEW
 * post it is the reviewer's identity, which readers of the comments must not learn.
 */
public record CommentResponse(
        String id, TargetType targetType, String targetId, String authorId,
        String parentCommentId, String content, Instant createdAt, Instant updatedAt) {

    public static CommentResponse from(Comment comment) {
        return new CommentResponse(comment.getId(), comment.getTargetType(), comment.getTargetId(),
                comment.getAuthorId(), comment.getParentCommentId(), comment.getContent(),
                comment.getCreatedAt(), comment.getUpdatedAt());
    }
}
