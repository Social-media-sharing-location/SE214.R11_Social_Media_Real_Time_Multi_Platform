package com.socialapp.reaction.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ApiException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.reaction.client.CommentAccessClient;
import com.socialapp.reaction.client.PostAccessClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReactionTargetAccessService {

    private static final ContentAccessResponse MISSING = new ContentAccessResponse(false, false, null);

    private final PostAccessClient postAccessClient;
    private final CommentAccessClient commentAccessClient;

    /**
     * Read access to reaction/saved history. Uses privacy-only read endpoints so
     * permanently closed Places stay readable while unauthorized targets look missing (404).
     */
    public ContentAccessResponse requireReadable(TargetType type, String targetId, String viewerId) {
        ContentAccessResponse access = checkRead(type, targetId, viewerId);
        if (!access.exists() || !access.accessible()) {
            throw new ResourceNotFoundException("Reaction target not found");
        }
        return access;
    }

    /**
     * Visibility check for saved-item list reads (`GET /api/saved/mine`).
     * Uses single-RPC `check` so unauthorized/unfriended/blocked targets (both place-linked
     * and legacy) and retired REEL/STORY rows stay hidden while permanently closed Places
     * keep previously saved history readable.
     */
    public boolean isVisibleForSaved(TargetType type, String targetId, String viewerId) {
        ContentAccessResponse access = check(type, targetId, viewerId);
        return access != null
                && access.exists()
                && (access.accessible() || ContentAccessResponse.DENIAL_PLACE_CLOSED.equals(access.denialCode()));
    }

    /**
     * Write access for new reactions or saved items via a single RPC.
     * Upstream returns exists=false when unreadable (404, no existence leak),
     * denialCode=PLACE_CLOSED when the Place is closed (409), and accessible=false otherwise (403 block).
     */
    public ContentAccessResponse requireInteractive(TargetType type, String targetId, String viewerId) {
        ContentAccessResponse access = check(type, targetId, viewerId);
        if (!access.exists()) {
            throw new ResourceNotFoundException("Reaction target not found");
        }
        if (!access.accessible()) {
            if (ContentAccessResponse.DENIAL_PLACE_CLOSED.equals(access.denialCode())) {
                throw new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED,
                        "Place is closed and no longer accepts new interactions");
            }
            throw new ForbiddenException("You do not have permission to interact with this content");
        }
        return access;
    }

    private ContentAccessResponse check(TargetType type, String targetId, String viewerId) {
        String normalizedViewer = viewerId == null ? "" : viewerId;
        return switch (type) {
            case POST -> callAccess("post-service", () -> postAccessClient.check(targetId, normalizedViewer));
            // Reels and Stories were removed from the SE214 P0 scope; their enum
            // values remain only so legacy rows still load. Treat them as gone.
            case REEL, STORY -> MISSING;
            case COMMENT -> callAccess("comment-service", () -> commentAccessClient.check(targetId, normalizedViewer));
        };
    }

    private ContentAccessResponse checkRead(TargetType type, String targetId, String viewerId) {
        String normalizedViewer = viewerId == null ? "" : viewerId;
        return switch (type) {
            case POST -> callAccess("post-service", () -> postAccessClient.checkRead(targetId, normalizedViewer));
            case REEL, STORY -> MISSING;
            case COMMENT -> callAccess("comment-service", () -> commentAccessClient.checkRead(targetId, normalizedViewer));
        };
    }

    private ContentAccessResponse callAccess(String service, Supplier<ContentAccessResponse> call) {
        try {
            ContentAccessResponse response = call.get();
            if (response == null) {
                throw new ServiceUnavailableException("Content access check is temporarily unavailable; please retry");
            }
            return response;
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("{} access check unavailable: {}", service, ex.toString());
            throw new ServiceUnavailableException("Content access check is temporarily unavailable; please retry");
        }
    }
}
