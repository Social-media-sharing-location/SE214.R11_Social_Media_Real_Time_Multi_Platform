package com.socialapp.post.controller;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;

/** Internal API for notification-service; no /api route is configured for it at the public gateway. */
@Hidden
@RestController
@RequestMapping("/internal/places")
@RequiredArgsConstructor
public class InternalPlaceReviewController {

    private final PlaceLinkedPostRepository posts;

    /**
     * Users who had a published REVIEW at the Place when it was taken over by an Official Fanpage.
     * Their REVIEWs are not changed in any way; this only tells notification-service whom to inform.
     */
    @GetMapping("/{placeId}/review-authors")
    public List<String> reviewAuthors(@PathVariable String placeId, @RequestParam String publishedUntil) {
        Instant until;
        try {
            until = Instant.parse(publishedUntil);
        } catch (DateTimeParseException invalid) {
            throw new BadRequestException("publishedUntil must be an ISO-8601 instant");
        }
        return posts.reviewAuthorsAt(placeId, until);
    }
}
