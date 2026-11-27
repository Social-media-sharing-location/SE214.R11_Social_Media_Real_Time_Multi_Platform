package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PostPayloadFailure;
import com.socialapp.post.service.ReviewRatingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** PB-02 Rating: putCommunityRating, getReviewRating, getPlaceRating. */
@RestController
@RequiredArgsConstructor
public class ReviewRatingController {
    private final ReviewRatingService ratings;

    @PutMapping("/api/reviews/{id}/community-rating")
    public ResponseEntity<?> putCommunityRating(
            @PathVariable String id,
            @RequestBody(required = false) JsonNode body,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader,
            @RequestParam(required = false) String actingFanpageId) {
        if ((fanpageHeader != null && !fanpageHeader.isBlank())
                || (actingFanpageId != null && !actingFanpageId.isBlank())) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Fanpage identity cannot submit Community Rating (BR-10, AT-48)");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .body(ApiResponse.success(ratings.putCommunityRating(id, body, key)));
    }

    @GetMapping("/api/reviews/{id}/rating-summary")
    public ResponseEntity<?> getReviewRating(
            @PathVariable String id,
            @RequestParam(required = false) String actingFanpageId,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader) {
        String effectiveFanpage = PostAudienceController.resolveFanpageContext(actingFanpageId, fanpageHeader);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .body(ApiResponse.success(ratings.reviewRating(id, CurrentUserContext.getUserId(), effectiveFanpage)));
    }

    @GetMapping("/api/places/{id}/rating")
    public ApiResponse<?> getPlaceRating(@PathVariable String id) {
        return ApiResponse.success(ratings.placeRating(id));
    }
}
