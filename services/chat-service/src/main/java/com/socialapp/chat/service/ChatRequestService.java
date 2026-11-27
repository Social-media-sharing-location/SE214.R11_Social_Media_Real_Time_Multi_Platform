package com.socialapp.chat.service;

import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.repository.ChatRequestRepository;
import com.socialapp.chat.repository.ChatRequestStore;
import com.socialapp.common.event.ChatRequestEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ResourceNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * SE214-44: chat requests from strangers and Official Fanpages. A request must be ACCEPTED by its
 * recipient before a direct conversation exists or any message can be sent. Accept and reject are
 * single atomic PENDING -> decided writes, so concurrent or repeated calls produce one outcome and
 * at most one conversation.
 */
@Slf4j
@Service
public class ChatRequestService {

    public static final String UPDATES_DESTINATION = "/queue/chat-requests";
    private static final int NOTE_MAX_LENGTH = 500;
    private static final int ID_MAX_LENGTH = 128;

    private final ChatRequestRepository requests;
    private final ChatRequestStore store;
    private final DirectChatAccess access;
    private final ChatService chatService;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final SimpMessagingTemplate messagingTemplate;
    private final Clock clock;

    @Autowired
    public ChatRequestService(
            ChatRequestRepository requests,
            ChatRequestStore store,
            DirectChatAccess access,
            ChatService chatService,
            KafkaTemplate<String, Object> kafkaTemplate,
            SimpMessagingTemplate messagingTemplate) {
        this(requests, store, access, chatService, kafkaTemplate, messagingTemplate, Clock.systemUTC());
    }

    ChatRequestService(
            ChatRequestRepository requests,
            ChatRequestStore store,
            DirectChatAccess access,
            ChatService chatService,
            KafkaTemplate<String, Object> kafkaTemplate,
            SimpMessagingTemplate messagingTemplate,
            Clock clock) {
        this.requests = requests;
        this.store = store;
        this.access = access;
        this.chatService = chatService;
        this.kafkaTemplate = kafkaTemplate;
        this.messagingTemplate = messagingTemplate;
        this.clock = clock;
    }

    /**
     * What a participant sees. The recipient (or another manager) of a Fanpage request sees the
     * Fanpage, not the personal account of the manager who sent it.
     */
    public record View(
            String id,
            String senderId,
            String fanpageId,
            String recipientId,
            String note,
            ChatRequestStatus status,
            String conversationId,
            Instant createdAt,
            Instant respondedAt) {

        static View of(ChatRequest request, String viewerId) {
            boolean hideManager = request.getFanpageId() != null && !viewerId.equals(request.getSenderId());
            return new View(
                    request.getId(),
                    hideManager ? null : request.getSenderId(),
                    request.getFanpageId(),
                    request.getRecipientId(),
                    request.getNote(),
                    request.getStatus(),
                    request.getConversationId(),
                    request.getCreatedAt(),
                    request.getRespondedAt());
        }
    }

    public record SendResult(View request, boolean created) {
    }

    public SendResult send(String senderId, String recipientId, String fanpageId) {
        return send(senderId, recipientId, fanpageId, null);
    }

    public SendResult send(String senderId, String recipientId, String fanpageId, String note) {
        String recipient = trimToNull(recipientId);
        if (recipient == null || recipient.length() > ID_MAX_LENGTH) {
            throw new BadRequestException("recipientId is required and must be at most 128 characters");
        }
        String page = trimToNull(fanpageId);
        if (page != null && page.length() > ID_MAX_LENGTH) {
            throw new BadRequestException("fanpageId must be at most 128 characters");
        }
        if (senderId.equals(recipient)) {
            throw new BadRequestException("You cannot send a chat request to yourself");
        }
        String trimmedNote = trimToNull(note);
        if (trimmedNote != null && trimmedNote.length() > NOTE_MAX_LENGTH) {
            throw new BadRequestException("Chat request note must be at most " + NOTE_MAX_LENGTH + " characters");
        }
        if (page != null) {
            access.requireFanpageSender(page, senderId);
        }
        boolean friends = access.requireNotBlocked(senderId, recipient).friends();
        if (page == null && friends) {
            throw new ConflictException("ALREADY_FRIENDS", "You are friends already; open the conversation directly");
        }
        String senderKey = ChatRequest.senderKey(senderId, page);
        boolean alreadyOpen = page == null
                ? requests.existsPersonalBetween(senderId, recipient, ChatRequestStatus.ACCEPTED)
                : requests.findFirstBySenderKeyAndRecipientIdAndStatus(senderKey, recipient, ChatRequestStatus.ACCEPTED).isPresent();
        if (alreadyOpen) {
            throw new ConflictException("CHAT_ALREADY_OPEN", "A chat request between you was already accepted");
        }
        if (page == null && requests.findFirstBySenderKeyAndRecipientIdAndStatus(
                ChatRequest.senderKey(recipient, null), senderId, ChatRequestStatus.PENDING).isPresent()) {
            throw new ConflictException(
                    "REVERSE_REQUEST_PENDING",
                    "This user already sent you a chat request; accept it instead");
        }
        Optional<ChatRequest> pending = requests.findFirstBySenderKeyAndRecipientIdAndStatus(
                senderKey, recipient, ChatRequestStatus.PENDING);
        if (pending.isPresent()) {
            return new SendResult(View.of(pending.get(), senderId), false);
        }
        ChatRequest request = ChatRequest.builder()
                .senderId(senderId)
                .fanpageId(page)
                .senderKey(senderKey)
                .recipientId(recipient)
                .note(trimmedNote)
                .status(ChatRequestStatus.PENDING)
                .createdAt(clock.instant())
                .build();
        ChatRequest saved;
        try {
            saved = requests.insert(request);
        } catch (DuplicateKeyException concurrentDuplicate) {
            // The partial unique index allows one PENDING request per sender identity and recipient.
            ChatRequest existing = requests.findFirstBySenderKeyAndRecipientIdAndStatus(
                    senderKey, recipient, ChatRequestStatus.PENDING).orElseThrow(() -> concurrentDuplicate);
            return new SendResult(View.of(existing, senderId), false);
        }
        publish(saved, List.of());
        push(saved.getRecipientId(), saved);
        return new SendResult(View.of(saved, senderId), true);
    }

    public List<View> incoming(String userId) {
        return requests.findByRecipientIdAndStatusOrderByCreatedAtDesc(userId, ChatRequestStatus.PENDING)
                .stream()
                .map(request -> View.of(request, userId))
                .toList();
    }

    public List<View> outgoing(String userId) {
        return requests.findBySenderIdAndStatusOrderByCreatedAtDesc(userId, ChatRequestStatus.PENDING)
                .stream()
                .filter(request -> request.getFanpageId() == null || isCurrentFanpageManagerSafe(request.getFanpageId(), userId))
                .map(request -> View.of(request, userId))
                .toList();
    }

    /** Outgoing PENDING requests sent for an Official Fanpage, accessible only to its current managers. */
    public List<View> outgoingForFanpage(String fanpageId, String userId) {
        String page = trimToNull(fanpageId);
        if (page == null || page.length() > ID_MAX_LENGTH) {
            throw new BadRequestException("fanpageId is required and must be at most 128 characters");
        }
        access.requireFanpageSender(page, userId);
        return requests.findByFanpageIdAndStatusOrderByCreatedAtDesc(page, ChatRequestStatus.PENDING)
                .stream()
                .map(request -> View.of(request, userId))
                .toList();
    }

    public View get(String requestId, String userId) {
        ChatRequest request = requests.findById(requestId)
                .filter(found -> canView(found, userId))
                .orElseThrow(() -> new ResourceNotFoundException("Chat request not found: " + requestId));
        return View.of(request, userId);
    }

    /**
     * Opens the conversation. Repeating an accept returns the same conversation; accepting a
     * rejected request is refused. Block (for personal requests) and the Fanpage's Official status
     * are checked again at this point, so an old request cannot open a channel that is no longer
     * allowed. A Fanpage request opens the Fanpage's conversation, and acceptance updates go only
     * to its current managers — never a former manager who lost the role.
     */
    public View accept(String requestId, String recipientId) {
        ChatRequest request = forRecipient(requestId, recipientId);
        if (request.getStatus() == ChatRequestStatus.REJECTED) {
            throw new ConflictException("CHAT_REQUEST_REJECTED", "This chat request was rejected");
        }
        if (request.getFanpageId() == null) {
            access.requireNotBlocked(request.getSenderId(), recipientId);
        } else {
            access.requireOfficialFanpage(request.getFanpageId(), request.getSenderId());
        }
        Instant now = clock.instant();
        boolean decidedNow = false;
        if (request.getStatus() == ChatRequestStatus.PENDING) {
            Optional<ChatRequest> decided = store.decide(requestId, recipientId, ChatRequestStatus.ACCEPTED, now);
            if (decided.isPresent()) {
                request = decided.get();
                decidedNow = true;
            } else {
                request = forRecipient(requestId, recipientId);
                if (request.getStatus() == ChatRequestStatus.REJECTED) {
                    throw new ConflictException("CHAT_REQUEST_REJECTED", "This chat request was rejected");
                }
            }
        }
        Conversation conversation = request.getFanpageId() == null
                ? chatService.openPrivate(request.getSenderId(), recipientId)
                : chatService.openFanpage(request.getFanpageId(), recipientId, request.getId());
        store.attachConversation(request.getId(), conversation.getId());
        request.setConversationId(conversation.getId());
        if (request.getFanpageId() == null) {
            store.settleReversePersonal(recipientId, request.getSenderId(), conversation.getId(), now);
        }
        if (decidedNow) {
            List<String> notifyTargets = request.getFanpageId() == null
                    ? List.of(request.getSenderId())
                    : access.fanpageManagers(request.getFanpageId());
            publish(request, notifyTargets);
            for (String targetId : notifyTargets) {
                push(targetId, request);
            }
        }
        return View.of(request, recipientId);
    }

    /** Rejecting twice is harmless; rejecting an accepted request is refused. No conversation is created. */
    public View reject(String requestId, String recipientId) {
        ChatRequest request = forRecipient(requestId, recipientId);
        if (request.getStatus() == ChatRequestStatus.PENDING) {
            request = store.decide(requestId, recipientId, ChatRequestStatus.REJECTED, clock.instant())
                    .orElseGet(() -> forRecipient(requestId, recipientId));
        }
        if (request.getStatus() == ChatRequestStatus.ACCEPTED) {
            throw new ConflictException("CHAT_REQUEST_ACCEPTED", "This chat request was already accepted");
        }
        return View.of(request, recipientId);
    }

    private boolean canView(ChatRequest request, String userId) {
        if (userId.equals(request.getRecipientId())) {
            return true;
        }
        if (request.getFanpageId() != null) {
            return access.isCurrentFanpageManager(request.getFanpageId(), userId);
        }
        return userId.equals(request.getSenderId());
    }

    private boolean isCurrentFanpageManagerSafe(String fanpageId, String userId) {
        try {
            return access.isCurrentFanpageManager(fanpageId, userId);
        } catch (RuntimeException failure) {
            log.warn("Could not verify Fanpage {} manager access for {}: {}", fanpageId, userId, failure.toString());
            return false;
        }
    }

    /** Requests addressed to someone else look like missing ones, so ids cannot be probed. */
    private ChatRequest forRecipient(String requestId, String recipientId) {
        return requests.findById(requestId)
                .filter(found -> recipientId.equals(found.getRecipientId()))
                .orElseThrow(() -> new ResourceNotFoundException("Chat request not found: " + requestId));
    }

    /** Only new and accepted requests are announced; a rejection is not reported to the sender. */
    private void publish(ChatRequest request, List<String> notifyTargets) {
        boolean fromFanpage = request.getFanpageId() != null;
        ChatRequestEvent event = new ChatRequestEvent(
                request.getId() + ":" + request.getStatus(),
                request.getId(),
                fromFanpage ? null : request.getSenderId(),
                request.getFanpageId(),
                request.getRecipientId(),
                request.getStatus().name(),
                request.getConversationId(),
                notifyTargets == null || notifyTargets.isEmpty() ? null : List.copyOf(notifyTargets),
                clock.instant());
        try {
            kafkaTemplate.send(KafkaTopics.CHAT_REQUEST, request.getRecipientId(), event);
        } catch (RuntimeException failure) {
            log.warn("Could not publish chat request event {}", event.eventId(), failure);
        }
    }

    private void push(String userId, ChatRequest request) {
        try {
            messagingTemplate.convertAndSendToUser(userId, UPDATES_DESTINATION, View.of(request, userId));
        } catch (RuntimeException failure) {
            log.warn("Could not push chat request {} to {}", request.getId(), userId, failure);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
