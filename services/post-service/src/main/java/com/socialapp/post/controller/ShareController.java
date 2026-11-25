package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.post.service.PlaceLinkedPostService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/shares")
@RequiredArgsConstructor
public class ShareController {
    private final PlaceLinkedPostService placeLinkedPosts;

    @PatchMapping("/{id}")
    public ResponseEntity<?> patchShare(
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        // Authentication, Idempotency-Key and payload rules live in PlaceLinkedPostService.updateShare.
        return ResponseEntity.ok(ApiResponse.success(placeLinkedPosts.updateShare(id, body, key)));
    }
}
