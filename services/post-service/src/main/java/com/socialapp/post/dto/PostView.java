package com.socialapp.post.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.socialapp.common.enums.Privacy;
import com.socialapp.post.entity.Post;

import java.time.Instant;
import java.util.List;

/**
 * Projection returned by batch, author, search, and page post endpoints.
 * Preserves every legacy {@link Post} JSON field while enriching place-linked typed posts
 * ({@code SHARE}, {@code REVIEW}, {@code PROMOTION}) with their full typed projection fields.
 */
public record PostView(
        String id,
        String authorId,
        String content,
        List<String> mediaUrls,
        Privacy privacy,
        List<String> customAudienceUserIds,
        List<String> taggedUserIds,
        String groupId,
        String pageId,
        String sharedPostId,
        String sharedReelId,
        int commentCount,
        int reactionCount,
        boolean pinned,
        int shareCount,
        Instant createdAt,
        Instant updatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String postId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String postType,
        @JsonInclude(JsonInclude.Include.NON_NULL) String visibility,
        @JsonInclude(JsonInclude.Include.NON_NULL) String placeId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String placeProposalId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String publishStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant publishedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long version,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer editCount,
        @JsonInclude(JsonInclude.Include.NON_NULL) String accessMode,
        @JsonInclude(JsonInclude.Include.NON_NULL) AuthorView author,
        @JsonInclude(JsonInclude.Include.NON_NULL) PermissionsView permissions,
        @JsonInclude(JsonInclude.Include.NON_NULL) ReviewView review,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<FanpageReviewReplyResponse> fanpageReplies
) {

    public record AuthorView(
            String id,
            @JsonInclude(JsonInclude.Include.NON_NULL) String displayName
    ) {
    }

    public record PermissionsView(
            boolean canViewAuthor,
            boolean canReact,
            boolean canComment,
            boolean canRate,
            boolean canFanpageReply
    ) {
    }

    public record ReviewAttributeView(
            String attributeId,
            int score
    ) {
    }

    public record ReviewView(
            Integer authorScore,
            List<ReviewAttributeView> attributes
    ) {
    }

    public static PostView fromLegacy(Post post) {
        return new PostView(
                post.getId(),
                post.getAuthorId(),
                post.getContent(),
                post.getMediaUrls() != null ? post.getMediaUrls() : List.of(),
                post.getPrivacy(),
                post.getCustomAudienceUserIds() != null ? post.getCustomAudienceUserIds() : List.of(),
                post.getTaggedUserIds() != null ? post.getTaggedUserIds() : List.of(),
                post.getGroupId(),
                post.getPageId(),
                post.getSharedPostId(),
                post.getSharedReelId(),
                post.getCommentCount(),
                post.getReactionCount(),
                post.isPinned(),
                post.getShareCount(),
                post.getCreatedAt(),
                post.getUpdatedAt(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    public static PostView fromTyped(
            Post post,
            String postType,
            String placeId,
            String placeProposalId,
            String publishStatus,
            Instant publishedAt,
            Long version,
            Integer editCount,
            String authorDisplayName,
            PermissionsView permissions,
            ReviewView review,
            List<FanpageReviewReplyResponse> fanpageReplies
    ) {
        String cleanDisplayName = (authorDisplayName != null && !authorDisplayName.isBlank())
                ? authorDisplayName.trim()
                : null;
        return new PostView(
                post.getId(),
                post.getAuthorId(),
                post.getContent(),
                post.getMediaUrls() != null ? post.getMediaUrls() : List.of(),
                post.getPrivacy(),
                post.getCustomAudienceUserIds() != null ? post.getCustomAudienceUserIds() : List.of(),
                post.getTaggedUserIds() != null ? post.getTaggedUserIds() : List.of(),
                post.getGroupId(),
                post.getPageId(),
                post.getSharedPostId(),
                post.getSharedReelId(),
                post.getCommentCount(),
                post.getReactionCount(),
                post.isPinned(),
                post.getShareCount(),
                post.getCreatedAt(),
                post.getUpdatedAt(),
                post.getId(),
                postType,
                post.getPrivacy() != null ? post.getPrivacy().name() : null,
                placeId,
                placeProposalId,
                publishStatus,
                publishedAt,
                version,
                editCount,
                "FULL",
                new AuthorView(post.getAuthorId(), cleanDisplayName),
                permissions,
                review,
                fanpageReplies
        );
    }
}
