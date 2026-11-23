package com.socialapp.post.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewRatingServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
    private final ReviewRatingRepository ratings = mock(ReviewRatingRepository.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private final ReviewRatingService service = new ReviewRatingService(posts, ratings, accounts,
            new PlaceLinkedPostAccess(relationships), Clock.fixed(now, ZoneOffset.UTC));

    @BeforeEach
    void setup() {
        CurrentUserContext.setForTests("rater", List.of("USER"));
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, false));
        when(posts.find("review")).thenReturn(Optional.of(review("PUBLIC")));
        when(posts.interactive("place")).thenReturn(true);
        when(ratings.summary("review")).thenReturn(new ReviewRatingRepository.Summary(1, 3.0));
        when(ratings.ratingOf("review", "rater")).thenReturn(Optional.of(3));
    }

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    private static Map<String, Object> review(String visibility) {
        var row = new HashMap<String, Object>();
        row.put("id", "review");
        row.put("author_id", "author");
        row.put("post_type", "REVIEW");
        row.put("privacy", visibility);
        row.put("place_id", "place");
        row.put("publish_status", "PUBLISHED");
        row.put("author_score", (short) 5);
        return row;
    }

    private void assertCode(Runnable call, int status, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
            assertThat(failure.status()).isEqualTo(status);
            assertThat(failure.code()).isEqualTo(code);
        });
    }

    @Test
    void ratingIsUpsertedAndReturnsReviewScore() throws Exception {
        var result = service.rate("review", mapper.readTree("{\"score\":3}"));
        verify(ratings).upsert("review", "rater", 3, now);
        assertThat(result).containsEntry("ratingCount", 1).containsEntry("communityAverage", 3.0)
                .containsEntry("score", 4.0).containsEntry("myRating", 3).containsEntry("authorScore", 5);
    }

    @Test
    void authorCannotRateOwnReview() throws Exception {
        CurrentUserContext.setForTests("author", List.of("USER"));
        assertCode(() -> rate("{\"score\":4}"), 403, "SELF_RATING_NOT_ALLOWED");
        verify(ratings, never()).upsert(anyString(), anyString(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"score\":0}", "{\"score\":6}", "{\"score\":2.5}", "{\"score\":\"3\"}", "{\"score\":null}",
            "{\"score\":99999999999}"})
    void scoreMustBeAnIntegerFromOneToFive(String body) {
        assertCode(() -> rate(body), 422, "INVALID_RATING_SCORE");
        verify(ratings, never()).upsert(anyString(), anyString(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"score\":3,\"raterId\":\"someone\"}"})
    void payloadMustOnlyCarryScore(String body) {
        assertCode(() -> rate(body), 422, "INVALID_RATING_PAYLOAD");
    }

    @Test
    void anonymousAndInactiveUsersCannotRate() {
        CurrentUserContext.clearForTests();
        assertCode(() -> rate("{\"score\":3}"), 401, "UNAUTHENTICATED");
        CurrentUserContext.setForTests("rater", List.of("USER"));
        when(accounts.get("rater")).thenReturn(ApiResponse.success(new PostAccountClient.Account("rater", "LOCKED")));
        assertCode(() -> rate("{\"score\":3}"), 403, "PERMISSION_DENIED");
    }

    @Test
    void invisibleOrUnpublishedReviewIsNotFound() {
        when(relationships.get("author", "rater")).thenReturn(new PostRelationshipClient.Relationship(true, false));
        assertCode(() -> rate("{\"score\":3}"), 404, "RESOURCE_NOT_FOUND");

        var share = review("PUBLIC");
        share.put("post_type", "SHARE");
        when(posts.find("review")).thenReturn(Optional.of(share));
        assertCode(() -> rate("{\"score\":3}"), 404, "RESOURCE_NOT_FOUND");

        var deleted = review("PUBLIC");
        deleted.put("publish_status", "DELETED");
        when(posts.find("review")).thenReturn(Optional.of(deleted));
        assertCode(() -> rate("{\"score\":3}"), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void closedPlaceRejectsRating() {
        when(posts.interactive("place")).thenReturn(false);
        assertCode(() -> rate("{\"score\":3}"), 409, "PLACE_CLOSED");
    }

    @Test
    void removingRatingDeletesOnlyTheCallersRow() {
        when(ratings.summary("review")).thenReturn(ReviewRatingRepository.Summary.NONE);
        when(ratings.ratingOf("review", "rater")).thenReturn(Optional.empty());
        var result = service.unrate("review");
        verify(ratings).delete("review", "rater");
        assertThat(result).containsEntry("ratingCount", 0).containsEntry("score", 5.0).containsEntry("myRating", null)
                .containsEntry("communityAverage", null);
    }

    private void rate(String body) {
        try {
            service.rate("review", mapper.readTree(body));
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
