package com.socialapp.comment.service;

import com.socialapp.comment.client.PostAccessClient;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CommentTargetAccessService {

    private static final ContentAccessResponse MISSING = new ContentAccessResponse(false, false, null);

    private final PostAccessClient postAccessClient;

    /**
     * Read access to a target's comment history. A target the viewer may not see is
     * reported as not found, so the response does not reveal that it exists.
     */
    public void requireReadable(TargetType type, String targetId, String viewerId) {
        ContentAccessResponse result = checkRead(type, targetId, viewerId);
        if (!result.exists() || !result.accessible()) {
            throw new ResourceNotFoundException("Comment target not found");
        }
    }

    /**
     * Access for a new interaction (create or edit). The target must be readable first;
     * a readable target that refuses interactions (closed Place, block) is forbidden.
     */
    public ContentAccessResponse requireInteractive(TargetType type, String targetId, String viewerId) {
        requireReadable(type, targetId, viewerId);
        ContentAccessResponse result = check(type, targetId, viewerId);
        if (!result.exists()) {
            throw new ResourceNotFoundException("Comment target not found");
        }
        if (!result.accessible()) {
            throw new ForbiddenException("This content no longer accepts new comments from you");
        }
        return result;
    }

    /** Interaction check without exceptions; also used for reactions on comments. */
    public ContentAccessResponse check(TargetType type, String targetId, String viewerId) {
        return switch (type) {
            case POST -> postAccessClient.check(targetId, normalizedViewer(viewerId));
            // Reels and Stories were removed from the SE214 P0 scope; their enum
            // values remain only so legacy rows still load. Treat them as gone.
            case REEL, STORY -> MISSING;
            case COMMENT -> throw new BadRequestException("Comments cannot be used as content targets");
        };
    }

    private ContentAccessResponse checkRead(TargetType type, String targetId, String viewerId) {
        return switch (type) {
            case POST -> postAccessClient.checkRead(targetId, normalizedViewer(viewerId));
            case REEL, STORY -> MISSING;
            case COMMENT -> throw new BadRequestException("Comments cannot be used as content targets");
        };
    }

    private String normalizedViewer(String viewerId) {
        return viewerId == null ? "" : viewerId;
    }
}
