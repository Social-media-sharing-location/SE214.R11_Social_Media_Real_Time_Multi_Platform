package com.socialapp.chat.repository;

import com.socialapp.chat.document.Conversation;

import java.time.Instant;
import java.util.Optional;

/**
 * Field-level conversation writes. Saving a whole {@link Conversation} that was read earlier would
 * restore a stale {@code participantIds}, putting back a member who left the group in the meantime (SE214-155).
 */
public interface ConversationUpdates {

    void updateLastMessage(String conversationId, String preview, Instant sentAt);

    void updateLastMessagePreview(String conversationId, String preview);

    /** Moves the reader's private watermark forward, never backward. */
    void updateLastReadAt(String conversationId, String reader, Instant readAt);

    /** Removes a current member from a GROUP and returns the updated document; empty when not a member. */
    Optional<Conversation> removeGroupMember(String conversationId, String userId);

    /** Replaces the owner only while {@code expectedOwnerId} still owns the group and {@code newOwnerId} is still in it. */
    boolean transferGroupOwner(String conversationId, String expectedOwnerId, String newOwnerId);

    void deleteGroupIfEmpty(String conversationId);
}
