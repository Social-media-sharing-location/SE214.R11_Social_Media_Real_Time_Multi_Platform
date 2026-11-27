package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PlaceLinkedPostService;
import com.socialapp.post.service.PostPayloadFailure;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reviews")
@RequiredArgsConstructor
public class ReviewController {
    private final PlaceLinkedPostService placeLinkedPosts;

    @PatchMapping("/{id}")
    public ResponseEntity<?> patchReview(
            @PathVariable String id,
            @RequestBody JsonNode body,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader,
            @RequestParam(required = false) String actingFanpageId) {
        if (!CurrentUserContext.isAuthenticated()) throw new UnauthorizedException("Authentication required");
        if ((fanpageHeader != null && !fanpageHeader.isBlank())
                || (actingFanpageId != null && !actingFanpageId.isBlank())) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Fanpage cannot edit user REVIEW posts (AT-33)");
        }
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new BadRequestException("Idempotency-Key is required (1–128 characters)");
        }
        return ResponseEntity.ok(ApiResponse.success(placeLinkedPosts.updateReview(id, body, key)));
    }
}
