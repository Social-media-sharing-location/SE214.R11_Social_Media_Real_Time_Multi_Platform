package com.socialapp.comment.service;

import com.socialapp.comment.client.UserRelationshipClient;
import com.socialapp.common.exception.ServiceUnavailableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * SE214-64: a block between a viewer and a comment's author (either direction)
 * rejects new interactions with that comment — replies and reactions. Existing
 * comments and reactions are never touched. If user-service cannot answer, the
 * interaction fails closed with 503 rather than slipping through.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CommentBlockGuard {

    private final UserRelationshipClient relationships;

    public boolean isBlocked(String authorId, String viewerId) {
        if (authorId == null || viewerId == null || viewerId.isBlank() || authorId.equals(viewerId)) {
            return false;
        }
        UserRelationshipClient.Relationship relationship;
        try {
            relationship = relationships.get(authorId, viewerId);
        } catch (RuntimeException e) {
            log.warn("user-service unavailable while checking block between {} and {}: {}",
                    authorId, viewerId, e.getMessage());
            throw new ServiceUnavailableException("Cannot verify block status right now; please try again");
        }
        return relationship == null || relationship.blocked();
    }
}
