package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PostAudienceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** PB-02 updatePostVisibility and listPlacePosts. */
@RestController
@RequiredArgsConstructor
public class PostAudienceController {
    private final PostAudienceService audience;

    @PatchMapping("/api/posts/{id}/visibility")
    public ResponseEntity<?> updatePostVisibility(@PathVariable String id, @RequestBody(required = false) JsonNode body,
                                                  @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .body(ApiResponse.success(audience.updateVisibility(id, body, key)));
    }

    @GetMapping("/api/places/{id}/posts")
    public ResponseEntity<?> listPlacePosts(@PathVariable String id,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size,
                                            @RequestParam(required = false) String actingFanpageId,
                                            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader) {
        String effectiveFanpage = resolveFanpageContext(actingFanpageId, fanpageHeader);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .body(ApiResponse.success(audience.listPlacePosts(id, CurrentUserContext.getUserId(), effectiveFanpage, page, size)));
    }

    static String resolveFanpageContext(String actingFanpageId, String fanpageHeader) {
        if (actingFanpageId != null && fanpageHeader != null
                && !actingFanpageId.trim().equals(fanpageHeader.trim())) {
            throw new BadRequestException("Conflicting actingFanpageId and X-Fanpage-Id");
        }
        return actingFanpageId != null ? actingFanpageId : fanpageHeader;
    }
}
