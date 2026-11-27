package com.socialapp.post.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;

/**
 * Public projection of an Official Fanpage reply on a Place REVIEW.
 * Deliberately excludes responderUserId, review authorId, profile URLs, media URLs,
 * and private author metadata (SE214-42, SRS BR-10, AT-34).
 */
public record FanpageReviewReplyResponse(
        String id,
        String reviewId,
        String placeId,
        String fanpageId,
        String fanpageName,
        boolean official,
        String content,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant createdAt,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant updatedAt
) {
}
