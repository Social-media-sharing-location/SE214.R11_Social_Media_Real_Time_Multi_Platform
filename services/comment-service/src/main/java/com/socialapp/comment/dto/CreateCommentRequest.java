package com.socialapp.comment.dto;

import com.socialapp.common.enums.TargetType;

/**
 * {@code targetOwnerId} is accepted for older clients but ignored: the owner is always
 * resolved by post-service, so a client can neither forge it nor need to know it.
 */
public record CreateCommentRequest(
        TargetType targetType, String targetId, String targetOwnerId, String content, String parentCommentId) {
}
