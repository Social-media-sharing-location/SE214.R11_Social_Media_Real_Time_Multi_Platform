package com.socialapp.chat.service;

import com.socialapp.chat.client.UserRelationshipClient;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ServiceUnavailableException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * SE214-64: a block in either direction stops new chat interactions between the
 * two users (starting a conversation, sending a message). Existing conversations
 * and messages are kept and stay readable. If user-service cannot answer, the
 * interaction fails closed with 503 instead of being let through.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatBlockGuard {

    private final UserRelationshipClient relationships;

    public void requireNotBlocked(String userId, String otherUserId) {
        if (userId == null || otherUserId == null || userId.equals(otherUserId)) {
            return;
        }
        UserRelationshipClient.Relationship relationship;
        try {
            relationship = relationships.get(otherUserId, userId);
        } catch (RuntimeException e) {
            log.warn("user-service unavailable while checking block between {} and {}: {}",
                    userId, otherUserId, e.getMessage());
            throw new ServiceUnavailableException("Cannot verify block status right now; please try again");
        }
        if (relationship == null || relationship.blocked()) {
            throw new ForbiddenException("You cannot message this user because a block exists between you");
        }
    }
}
