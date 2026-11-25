package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PostPayloadFailure;
import com.socialapp.post.service.ReviewRatingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReviewRatingControllerTest {
    private final ReviewRatingService service = mock(ReviewRatingService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ReviewRatingController(service))
            .setControllerAdvice(new GlobalExceptionHandler(), new PostPayloadExceptionHandler()).build();

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void putCommunityRatingIsPrivateNoStoreAndForwardsKeyAndBody() throws Exception {
        when(service.putCommunityRating(eq("r1"), any(), eq("key-1")))
                .thenReturn(mapper.createObjectNode().put("reviewId", "r1").put("myScore", 4));
        mvc.perform(put("/api/reviews/r1/community-rating").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"score\":4}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("no-store"), org.hamcrest.Matchers.containsString("private"))))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.reviewId").value("r1"))
                .andExpect(jsonPath("$.data.myScore").value(4));
        verify(service).putCommunityRating(eq("r1"), any(), eq("key-1"));
    }

    @Test
    void putCommunityRatingMapsFailuresToTheirStatus() throws Exception {
        when(service.putCommunityRating(eq("r1"), any(), any()))
                .thenThrow(new PostPayloadFailure(403, "SELF_RATING_NOT_ALLOWED", "Authors cannot rate their own REVIEW"));
        mvc.perform(put("/api/reviews/r1/community-rating").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"score\":4}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SELF_RATING_NOT_ALLOWED"));
    }

    @Test
    void ratingSummaryIsPrivateNoStoreAndPassesViewerAndFanpageContext() throws Exception {
        CurrentUserContext.setForTests("viewer", List.of("USER"));
        when(service.reviewRating("r1", "viewer", "page")).thenReturn(mapper.createObjectNode().put("reviewId", "r1"));
        mvc.perform(get("/api/reviews/r1/rating-summary").param("actingFanpageId", "page"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data.reviewId").value("r1"));
        verify(service).reviewRating("r1", "viewer", "page");
    }

    @Test
    void placeRatingIsPublicEnvelope() throws Exception {
        when(service.placeRating("p1")).thenReturn(mapper.createObjectNode().put("placeId", "p1").put("nReview", 2));
        mvc.perform(get("/api/places/p1/rating"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.placeId").value("p1"))
                .andExpect(jsonPath("$.data.nReview").value(2));
    }

    @Test
    void placeRatingNotFoundIs404() throws Exception {
        when(service.placeRating("gone")).thenThrow(new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found"));
        mvc.perform(get("/api/places/gone/rating")).andExpect(status().isNotFound());
    }
}
