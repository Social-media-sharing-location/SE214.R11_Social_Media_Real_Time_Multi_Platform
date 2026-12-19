package com.socialapp.chat.controller;

import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.Message;
import com.socialapp.chat.dto.ConversationSummaryDto;
import com.socialapp.chat.dto.CreateConversationRequest;
import com.socialapp.chat.dto.PresenceBatchRequest;
import com.socialapp.chat.service.ChatService;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    @PostMapping("/conversations")
    public ResponseEntity<ApiResponse<Conversation>> createConversation(@RequestBody CreateConversationRequest request) {
        Conversation conversation = chatService.createConversation(request.participantIds(), request.name());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(conversation));
    }

    @PostMapping("/conversations/{id}/leave")
    public ResponseEntity<ApiResponse<Void>> leaveGroup(@PathVariable String id) {
        chatService.leaveGroup(id, CurrentUserContext.getUserId());
        return ResponseEntity.ok(ApiResponse.success("Left group chat", null));
    }

    /** The caller's conversations, or with {@code fanpageId} the inbox of a Fanpage the caller manages now (SE214-44). */
    @GetMapping("/conversations")
    public ResponseEntity<ApiResponse<List<ConversationSummaryDto>>> getConversations(
            @RequestParam(required = false) String fanpageId,
            @RequestHeader(value = "X-Fanpage-Id", required = false) String fanpageHeader) {
        if (!isBlank(fanpageId) && !isBlank(fanpageHeader) && !fanpageId.trim().equals(fanpageHeader.trim())) {
            throw new BadRequestException("fanpageId query parameter and X-Fanpage-Id header must match");
        }
        String resolvedFanpage = isBlank(fanpageId) ? fanpageHeader : fanpageId;
        String userId = CurrentUserContext.getUserId();
        return ResponseEntity.ok(ApiResponse.success(isBlank(resolvedFanpage)
                ? chatService.getConversations(userId)
                : chatService.getFanpageConversations(resolvedFanpage.trim(), userId)));
    }

    @GetMapping("/conversations/{id}/messages")
    public ResponseEntity<ApiResponse<PageResponse<Message>>> getMessages(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0) {
            throw new BadRequestException("page must be >= 0");
        }
        if (size < 1 || size > 100) {
            throw new BadRequestException("size must be between 1 and 100");
        }
        Pageable pageable = PageRequest.of(page, size);
        return ResponseEntity.ok(ApiResponse.success(
                PageResponse.from(chatService.getMessages(id, CurrentUserContext.getUserId(), pageable))));
    }

    @PostMapping("/conversations/{id}/read")
    public ResponseEntity<ApiResponse<Void>> markRead(@PathVariable String id) {
        chatService.markRead(id, CurrentUserContext.getUserId());
        return ResponseEntity.ok(ApiResponse.success("Marked as read", null));
    }

    @DeleteMapping("/messages/{id}")
    public ResponseEntity<ApiResponse<Message>> deleteMessage(@PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.success(
                "Message deleted", chatService.deleteMessage(id, CurrentUserContext.getUserId())));
    }

    @GetMapping("/presence/{userId}")
    public ResponseEntity<ApiResponse<Map<String, Boolean>>> getPresence(@PathVariable String userId) {
        String viewerId = requireAuthenticatedUser();
        return ResponseEntity.ok(ApiResponse.success(Map.of("online", chatService.isOnline(viewerId, userId))));
    }

    @PostMapping("/presence/batch")
    public ResponseEntity<ApiResponse<Map<String, Boolean>>> getPresenceBatch(
            @RequestBody(required = false) PresenceBatchRequest request) {
        String viewerId = requireAuthenticatedUser();
        List<String> userIds = (request != null && request.userIds() != null) ? request.userIds() : List.of();
        return ResponseEntity.ok(ApiResponse.success(chatService.onlineStatuses(viewerId, userIds)));
    }

    private static String requireAuthenticatedUser() {
        String userId = CurrentUserContext.getUserId();
        if (isBlank(userId)) {
            throw new UnauthorizedException("Authentication required");
        }
        return userId.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
