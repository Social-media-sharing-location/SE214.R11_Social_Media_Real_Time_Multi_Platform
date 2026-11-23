package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PostAudienceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class PostAudienceController {
    private final PostAudienceService audience;

    /** One-way FRIENDS → PUBLIC upgrade of a published place-linked Post; owner only and idempotent. */
    @PatchMapping("/api/posts/{id}/visibility")
    public ResponseEntity<?> changeVisibility(@PathVariable String id, @RequestBody(required = false) JsonNode body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .body(ApiResponse.success(audience.changeVisibility(id, body)));
    }

    /** Place page REVIEW list; author identity depends on the viewer, so responses are never shared-cached. */
    @GetMapping("/api/places/{id}/reviews")
    public ResponseEntity<?> placeReviews(@PathVariable String id,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.VARY, "X-User-Id")
                .body(ApiResponse.success(audience.placeReviews(id, CurrentUserContext.getUserId(), page, size)));
    }
}
