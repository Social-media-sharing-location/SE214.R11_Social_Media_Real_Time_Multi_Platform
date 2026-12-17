package com.socialapp.comment.service;

import com.socialapp.comment.client.PostAccessClient;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ApiException;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.function.Supplier;

@Slf4j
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
     * Access for a new interaction (create or edit) via a single RPC.
     * PostService.commentAccess returns exists=false when unreadable (404, no existence leak),
     * denialCode=PLACE_CLOSED when the Place is closed (409), and accessible=false otherwise (403 block).
     */
    public ContentAccessResponse requireInteractive(TargetType type, String targetId, String viewerId) {
        ContentAccessResponse result = check(type, targetId, viewerId);
        if (!result.exists()) {
            throw new ResourceNotFoundException("Comment target not found");
        }
        if (!result.accessible()) {
            if (ContentAccessResponse.DENIAL_PLACE_CLOSED.equals(result.denialCode())) {
                throw new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED,
                        "Place is closed and no longer accepts new comments");
            }
            throw new ForbiddenException("This content no longer accepts new comments from you");
        }
        return result;
    }

    /** Interaction check without exceptions; also used for reactions on comments. */
    public ContentAccessResponse check(TargetType type, String targetId, String viewerId) {
        return switch (type) {
            case POST -> callPostAccess(() -> postAccessClient.check(targetId, normalizedViewer(viewerId)));
            // Reels and Stories were removed from the SE214 P0 scope; their enum
            // values remain only so legacy rows still load. Treat them as gone.
            case REEL, STORY -> MISSING;
            case COMMENT -> throw new BadRequestException("Comments cannot be used as content targets");
        };
    }

    ContentAccessResponse checkRead(TargetType type, String targetId, String viewerId) {
        return switch (type) {
            case POST -> callPostAccess(() -> postAccessClient.checkRead(targetId, normalizedViewer(viewerId)));
            case REEL, STORY -> MISSING;
            case COMMENT -> throw new BadRequestException("Comments cannot be used as content targets");
        };
    }

    private ContentAccessResponse callPostAccess(Supplier<ContentAccessResponse> call) {
        try {
            ContentAccessResponse response = call.get();
            if (response == null) {
                throw new ServiceUnavailableException("Post access check is temporarily unavailable; please retry");
            }
            return response;
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("post-service access check unavailable: {}", ex.toString());
            throw new ServiceUnavailableException("Post access check is temporarily unavailable; please retry");
        }
    }

    private String normalizedViewer(String viewerId) {
        return viewerId == null ? "" : viewerId;
    }
}
