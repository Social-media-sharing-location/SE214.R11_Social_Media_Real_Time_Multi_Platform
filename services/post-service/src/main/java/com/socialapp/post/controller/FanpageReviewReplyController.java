package com.socialapp.post.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.dto.FanpageReviewReplyResponse;
import com.socialapp.post.service.FanpageReviewReplyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Official Fanpage REVIEW reply endpoints (SE214-42, SRS BR-10, AT-34).
 */
@RestController
@RequestMapping("/api/reviews")
@RequiredArgsConstructor
public class FanpageReviewReplyController {

    private final FanpageReviewReplyService replyService;

    @PostMapping("/{id}/fanpage-reply")
    public ResponseEntity<ApiResponse<FanpageReviewReplyResponse>> createReply(
            @PathVariable String id,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader,
            @RequestParam(required = false) String actingFanpageId,
            @RequestBody(required = false) String rawBody) {
        FanpageReviewReplyResponse created = replyService.createReply(
                id, rawBody, idempotencyKey, fanpageHeader, actingFanpageId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(ApiResponse.success("Official Fanpage reply created", created));
    }

    @GetMapping("/{id}/fanpage-replies")
    public ResponseEntity<ApiResponse<List<FanpageReviewReplyResponse>>> listReplies(@PathVariable String id) {
        List<FanpageReviewReplyResponse> replies = replyService.listReplies(id, CurrentUserContext.getUserId());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("Vary", "Authorization")
                .body(ApiResponse.success(replies));
    }
}
