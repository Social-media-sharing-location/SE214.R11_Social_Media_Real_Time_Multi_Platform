package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.post.service.ReviewRatingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Community Rating of a REVIEW by the current user (PUT is create-or-update, DELETE removes it). */
@RestController
@RequestMapping("/api/reviews/{id}/rating")
@RequiredArgsConstructor
public class ReviewRatingController {
    private final ReviewRatingService ratings;

    @PutMapping
    public ResponseEntity<?> rate(@PathVariable String id, @RequestBody(required = false) JsonNode body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(ratings.rate(id, body)));
    }

    @DeleteMapping
    public ResponseEntity<?> unrate(@PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(ratings.unrate(id)));
    }
}
