package com.socialapp.feed.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record PostDto(
        String id,
        String authorId,
        String content,
        List<String> mediaUrls,
        String privacy,
        List<String> taggedUserIds,
        String groupId,
        String pageId,
        String sharedPostId,
        long commentCount,
        long reactionCount,
        boolean pinned,
        long shareCount,
        Instant createdAt,
        String postType,
        String placeId,
        Integer authorScore,
        FeedRecommendations.Reason recommendationReason
) {
    public PostDto(
            String id, String authorId, String content, List<String> mediaUrls, String privacy,
            List<String> taggedUserIds, String groupId, String pageId, String sharedPostId, long commentCount,
            long reactionCount, boolean pinned, long shareCount, Instant createdAt, String postType, String placeId
    ) {
        this(id, authorId, content, mediaUrls, privacy, taggedUserIds, groupId, pageId, sharedPostId,
                commentCount, reactionCount, pinned, shareCount, createdAt, postType, placeId, null, null);
    }

    public PostDto(
            String id,
            String authorId,
            String content,
            List<String> mediaUrls,
            String privacy,
            List<String> taggedUserIds,
            String groupId,
            String pageId,
            String sharedPostId,
            long commentCount,
            long reactionCount,
            boolean pinned,
            long shareCount,
            Instant createdAt
    ) {
        this(id, authorId, content, mediaUrls, privacy, taggedUserIds, groupId, pageId, sharedPostId,
                commentCount, reactionCount, pinned, shareCount, createdAt, null, null);
    }

    public PostDto withRecommendation(FeedRecommendations.Item item) {
        return new PostDto(id, authorId, content, mediaUrls, privacy, taggedUserIds, groupId, pageId, sharedPostId,
                commentCount, reactionCount, pinned, shareCount, createdAt, postType, placeId,
                item.authorScore(), item.reason());
    }
}
