package com.socialapp.notification.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** post-service's private list of users with a published REVIEW at a Place up to a moment. */
@FeignClient(name = "post-service", contextId = "notificationPlaceReviewAuthorsClient")
public interface PlaceReviewAuthorsClient {
    @GetMapping("/internal/places/{placeId}/review-authors")
    List<String> reviewAuthors(@PathVariable("placeId") String placeId,
                               @RequestParam("publishedUntil") String publishedUntil);
}
