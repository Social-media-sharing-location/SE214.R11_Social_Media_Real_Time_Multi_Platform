package com.socialapp.chat.controller;

import com.socialapp.chat.dto.SendChatRequest;
import com.socialapp.chat.service.ChatRequestService;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** SE214-44: chat requests. The acting user always comes from the gateway, never from the body. */
@RestController
@RequestMapping("/api/chat/requests")
public class ChatRequestController {

    private final ChatRequestService chatRequests;

    public ChatRequestController(ChatRequestService chatRequests) {
        this.chatRequests = chatRequests;
    }

    /** 201 when a new request was stored, 200 when the same PENDING request already existed. */
    @PostMapping
    public ResponseEntity<ApiResponse<ChatRequestService.View>> send(
            @RequestBody(required = false) SendChatRequest body,
            @RequestHeader(value = "X-Fanpage-Id", required = false) String fanpageHeader) {
        if (body == null) {
            throw new BadRequestException("recipientId is required");
        }
        if (!isBlank(body.fanpageId())
                && !isBlank(fanpageHeader)
                && !body.fanpageId().trim().equals(fanpageHeader.trim())) {
            throw new BadRequestException("fanpageId in body and X-Fanpage-Id header must match");
        }
        String fanpageId = isBlank(body.fanpageId()) ? fanpageHeader : body.fanpageId();
        var result = chatRequests.send(currentUser(), body.recipientId(), fanpageId, body.note());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.success(result.request()));
    }

    /** PENDING requests addressed to the caller ({@code box=incoming}) or sent by the caller ({@code box=outgoing}). */
    @GetMapping
    public ApiResponse<List<ChatRequestService.View>> list(@RequestParam(defaultValue = "incoming") String box) {
        String userId = currentUser();
        return switch (box) {
            case "incoming" -> ApiResponse.success(chatRequests.incoming(userId));
            case "outgoing" -> ApiResponse.success(chatRequests.outgoing(userId));
            default -> throw new BadRequestException("box must be incoming or outgoing");
        };
    }

    @GetMapping("/incoming")
    public ApiResponse<List<ChatRequestService.View>> incoming() {
        return ApiResponse.success(chatRequests.incoming(currentUser()));
    }

    @GetMapping("/outgoing")
    public ApiResponse<List<ChatRequestService.View>> outgoing() {
        return ApiResponse.success(chatRequests.outgoing(currentUser()));
    }

    @GetMapping("/{id}")
    public ApiResponse<ChatRequestService.View> get(@PathVariable String id) {
        return ApiResponse.success(chatRequests.get(id, currentUser()));
    }

    @PostMapping("/{id}/accept")
    public ApiResponse<ChatRequestService.View> accept(@PathVariable String id) {
        return ApiResponse.success("Chat request accepted", chatRequests.accept(id, currentUser()));
    }

    @PostMapping("/{id}/reject")
    public ApiResponse<ChatRequestService.View> reject(@PathVariable String id) {
        return ApiResponse.success("Chat request rejected", chatRequests.reject(id, currentUser()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> invalidJson() {
        return ResponseEntity.badRequest().body(ApiResponse.error("Invalid request body"));
    }

    private static String currentUser() {
        String userId = CurrentUserContext.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new UnauthorizedException("Authentication required");
        }
        return userId;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
