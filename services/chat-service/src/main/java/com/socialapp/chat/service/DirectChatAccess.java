package com.socialapp.chat.service;

import com.socialapp.chat.client.ChatFanpageClient;
import com.socialapp.chat.client.UserRelationshipClient;
import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.repository.ChatRequestRepository;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ServiceUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * SE214-44: decides who may open, read or write in a direct conversation.
 * <ul>
 *   <li>Friends (an accepted friendship, not a Follow) may message each other directly.</li>
 *   <li>Anyone else needs an ACCEPTED chat request first (AT-35).</li>
 *   <li>A Fanpage conversation has the Fanpage itself as a participant ({@code [fanpageId, recipientId]}).
 *       Whoever manages the Official Fanpage right now reads and writes as the Fanpage; a manager who lost
 *       the role, or a Fanpage that is no longer Official, loses access on the next request.</li>
 *   <li>A Block in either direction stops new requests and messages without deleting history (AT-36/37, SE214-64).</li>
 * </ul>
 * Every lookup fails closed: if user-service or fanpage-service cannot answer, nothing is opened or written.
 */
@Slf4j
@Component
public class DirectChatAccess {

    public static final String CHAT_REQUEST_REQUIRED = "CHAT_REQUEST_REQUIRED";
    public static final String BLOCKED = "BLOCKED";
    public static final String FANPAGE_CHAT_NOT_ALLOWED = "FANPAGE_CHAT_NOT_ALLOWED";

    private final UserRelationshipClient relationships;
    private final ChatFanpageClient fanpages;
    private final ChatRequestRepository requests;

    public DirectChatAccess(
            UserRelationshipClient relationships,
            ChatFanpageClient fanpages,
            ChatRequestRepository requests) {
        this.relationships = relationships;
        this.fanpages = fanpages;
        this.requests = requests;
    }

    /** Relationship between two different users; throws when blocked or when it cannot be checked. */
    public UserRelationshipClient.Relationship requireNotBlocked(String userA, String userB) {
        UserRelationshipClient.Relationship relationship;
        try {
            relationship = relationships.get(userA, userB);
        } catch (RuntimeException failure) {
            throw new ServiceUnavailableException("Cannot verify the relationship right now; please retry");
        }
        if (relationship == null) {
            throw new ServiceUnavailableException("Cannot verify the relationship right now; please retry");
        }
        if (relationship.blocked()) {
            throw new ForbiddenException(BLOCKED, "A block exists between these users");
        }
        return relationship;
    }

    /**
     * Presence block check (#226): returns {@code true} if a block exists in either direction
     * OR if user-service cannot be reached (fail-closed -> hide online status).
     */
    public boolean isBlockedOrUnavailable(String viewerId, String targetUserId) {
        if (viewerId == null || viewerId.isBlank() || targetUserId == null || targetUserId.isBlank()) {
            return false;
        }
        if (viewerId.equals(targetUserId)) {
            return false;
        }
        try {
            UserRelationshipClient.Relationship relationship = relationships.get(viewerId, targetUserId);
            return relationship == null || relationship.blocked();
        } catch (RuntimeException failure) {
            log.warn("Could not check block status for presence ({} -> {}): {}", viewerId, targetUserId, failure.toString());
            return true;
        }
    }

    /**
     * C-12: checks whether a personal user has read receipts enabled. Fails safe to {@code true}
     * (the default UserProfile preference) when user-service is unreachable so chat reading never breaks.
     */
    public boolean isReadReceiptsEnabled(String userId) {
        if (userId == null || userId.isBlank()) {
            return true;
        }
        try {
            UserRelationshipClient.ReadReceipts response = relationships.readReceipts(userId);
            return response == null || response.readReceiptsEnabled();
        } catch (RuntimeException failure) {
            log.warn("Could not check readReceiptsEnabled for {}: {}", userId, failure.toString());
            return true;
        }
    }

    /** A personal 1-1 conversation may be opened by friends, or after a chat request was accepted. */
    public void requireCanOpenPersonal(String userA, String userB) {
        UserRelationshipClient.Relationship relationship = requireNotBlocked(userA, userB);
        if (relationship.friends() || requests.existsPersonalBetween(userA, userB, ChatRequestStatus.ACCEPTED)) {
            return;
        }
        throw chatRequestRequired();
    }

    /** Group conversations are only created between friends; strangers go through a chat request. */
    public void requireFriends(String userA, String userB) {
        if (!requireNotBlocked(userA, userB).friends()) {
            throw chatRequestRequired();
        }
    }

    /** {@code userId} may act for {@code fanpageId} only while the Fanpage is Official and {@code userId} manages it. */
    public void requireFanpageSender(String fanpageId, String userId) {
        if (!fanpageAccess(fanpageId, userId).manager()) {
            throw fanpageNotAllowed();
        }
    }

    /** True only while {@code fanpageId} is Official and {@code userId} currently manages it. */
    public boolean isCurrentFanpageManager(String fanpageId, String userId) {
        if (fanpageId == null || fanpageId.isBlank() || userId == null || userId.isBlank()) {
            return false;
        }
        return fanpageAccess(fanpageId, userId).manager();
    }

    /**
     * Current managers of an Official Fanpage. Fails closed (empty list) on lookup failure so a
     * former manager is never guessed or notified.
     */
    public List<String> fanpageManagers(String fanpageId) {
        if (fanpageId == null || fanpageId.isBlank()) {
            return List.of();
        }
        try {
            List<String> managers = fanpages.chatManagers(fanpageId);
            if (managers == null || managers.isEmpty()) {
                return List.of();
            }
            Set<String> unique = new LinkedHashSet<>();
            for (String managerId : managers) {
                if (managerId != null && !managerId.isBlank()) {
                    unique.add(managerId.trim());
                }
            }
            return new ArrayList<>(unique);
        } catch (RuntimeException failure) {
            log.warn("Could not look up the managers of Fanpage {}: {}", fanpageId, failure.toString());
            return List.of();
        }
    }

    /**
     * A Fanpage request stays acceptable while the Fanpage is Official, even if the manager who sent it
     * has since left: the conversation belongs to the Fanpage, and its current managers take it over.
     */
    public void requireOfficialFanpage(String fanpageId, String requestSenderId) {
        if (!fanpageAccess(fanpageId, requestSenderId).official()) {
            throw fanpageNotAllowed();
        }
    }

    /**
     * The identity {@code userId} reads and writes as in this conversation: {@code userId} itself when
     * it is a participant, or the Fanpage when {@code userId} currently manages the Official Fanpage
     * taking part in it. Anyone else (including a former manager) is refused.
     */
    public String requireMember(Conversation conversation, String userId) {
        if (userId != null && conversation.getParticipantIds().contains(userId)) {
            return userId;
        }
        String fanpageId = conversation.getFanpageId();
        if (userId != null
                && fanpageId != null
                && conversation.getParticipantIds().contains(fanpageId)
                && fanpageAccess(fanpageId, userId).manager()) {
            return fanpageId;
        }
        throw new ForbiddenException("Not a participant of this conversation");
    }

    /**
     * Checked on every message before anything is stored or broadcast. Returns the identity the
     * message is sent as (see {@link #requireMember}).
     */
    public String requireCanSend(Conversation conversation, String userId) {
        String identity = requireMember(conversation, userId);
        if (conversation.getType() != ConversationType.PRIVATE) {
            // A Block made after the group was created stops new messages in both directions (AT-37, SE214-64).
            for (String participantId : conversation.getParticipantIds()) {
                if (!participantId.equals(identity)) {
                    requireNotBlocked(identity, participantId);
                }
            }
            return identity;
        }
        String otherId = conversation.getParticipantIds().stream()
                .filter(id -> !id.equals(identity))
                .findFirst()
                .orElse(null);
        if (otherId == null) {
            return identity;
        }
        String fanpageId = conversation.getFanpageId();
        if (fanpageId == null) {
            requireCanOpenPersonal(userId, otherId);
            return identity;
        }
        ChatRequest request = conversation.getChatRequestId() == null
                ? null
                : requests.findById(conversation.getChatRequestId()).orElse(null);
        if (request == null
                || request.getStatus() != ChatRequestStatus.ACCEPTED
                || !fanpageId.equals(request.getFanpageId())) {
            throw chatRequestRequired();
        }
        if (identity.equals(fanpageId)) {
            // The manager writing for the Fanpage; requireMember already checked the current role.
            requireNotBlocked(userId, otherId);
        } else {
            // The recipient writing to the Fanpage; stop new messages once the Fanpage loses Official status.
            requireOfficialFanpage(fanpageId, userId);
        }
        return identity;
    }

    /**
     * Personal accounts that receive a new message live: the user participants, plus the current
     * managers of a Fanpage participant. If the managers cannot be looked up the message is still
     * stored and they read it on their next reload; nobody outside the current list is ever added.
     */
    public List<String> deliveryTargets(Conversation conversation) {
        String fanpageId = conversation.getFanpageId();
        Set<String> targets = new LinkedHashSet<>();
        for (String participantId : conversation.getParticipantIds()) {
            if (!participantId.equals(fanpageId)) {
                targets.add(participantId);
            }
        }
        if (fanpageId != null && conversation.getParticipantIds().contains(fanpageId)) {
            targets.addAll(fanpageManagers(fanpageId));
        }
        return new ArrayList<>(targets);
    }

    private ChatFanpageClient.ChatAccess fanpageAccess(String fanpageId, String userId) {
        ChatFanpageClient.ChatAccess access;
        try {
            access = fanpages.chatAccess(fanpageId, userId);
        } catch (RuntimeException failure) {
            throw new ServiceUnavailableException("Cannot verify the Fanpage right now; please retry");
        }
        if (access == null) {
            throw new ServiceUnavailableException("Cannot verify the Fanpage right now; please retry");
        }
        return new ChatFanpageClient.ChatAccess(access.official(), access.official() && access.manager());
    }

    private static ForbiddenException fanpageNotAllowed() {
        return new ForbiddenException(
                FANPAGE_CHAT_NOT_ALLOWED,
                "Only a manager of an Official Fanpage may send chat requests for it");
    }

    private static ForbiddenException chatRequestRequired() {
        return new ForbiddenException(
                CHAT_REQUEST_REQUIRED,
                "A chat request must be accepted before messaging this user");
    }
}
