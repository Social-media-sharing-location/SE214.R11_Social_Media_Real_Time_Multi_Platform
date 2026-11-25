package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewRatingServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
    private final ReviewRatingRepository ratings = mock(ReviewRatingRepository.class);
    private final PlaceScoreRepository scores = mock(PlaceScoreRepository.class);
    private final PostIdempotencyRepository idempotency = mock(PostIdempotencyRepository.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final PlaceFanpageVerifier fanpages = mock(PlaceFanpageVerifier.class);
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private final ReviewRatingService service = new ReviewRatingService(posts, ratings, scores, idempotency, accounts,
            new PlaceLinkedPostAccess(relationships, fanpages), new com.fasterxml.jackson.databind.ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC));

    @BeforeEach
    void setup() {
        CurrentUserContext.setForTests("rater", List.of("USER"));
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, false));
        when(posts.find("review")).thenReturn(Optional.of(review("PUBLIC")));
        when(posts.interactive("place")).thenReturn(true);
        when(idempotency.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(ratings.summary("review")).thenReturn(Optional.of(new ReviewRatingRepository.Summary(5, 1, 3.0, 2)));
        when(ratings.ratingOf("review", "rater")).thenReturn(Optional.of(3));
    }

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    static Map<String, Object> review(String visibility) {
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

    static void assertCode(Runnable call, int status, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
            assertThat(failure.status()).isEqualTo(status);
            assertThat(failure.code()).isEqualTo(code);
        });
    }

    private JsonNode put(String body) {
        return put(body, "key-1");
    }

    private JsonNode put(String body, String key) {
        try {
            return service.putCommunityRating("review", mapper.readTree(body), key);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void putUpsertsAndReturnsReviewRatingSchema() {
        var result = put("{\"score\":3}");
        verify(ratings).upsert("review", "rater", 3, now);
        verify(idempotency).remember(eq("rater"), eq(ReviewRatingService.OPERATION), eq("key-1"), anyString(), eq(result.toString()));
        assertThat(result.toString()).isEqualTo("{\"reviewId\":\"review\",\"authorScore\":5,\"communityCount\":1,"
                + "\"communityAverage\":3.0,\"reviewScore\":4.0,\"weight\":2.0,\"myScore\":3,\"summaryVersion\":2}");
    }

    @Test
    void summaryVersionMovesOnlyWhenTheUpsertReallyChangedTheScore() {
        when(ratings.upsert("review", "rater", 3, now)).thenReturn(true);
        put("{\"score\":3}");
        verify(ratings).bumpSummaryVersion("review");
    }

    @Test
    void repeatedSameScoreDoesNotMoveTheSummaryVersion() {
        when(ratings.upsert("review", "rater", 3, now)).thenReturn(false);
        put("{\"score\":3}");
        verify(ratings, never()).bumpSummaryVersion(anyString());
    }

    @Test
    void sameKeyReplaysAndDifferentPayloadIsRejected() {
        var first = put("{\"score\":3}");
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(idempotency).remember(anyString(), anyString(), anyString(), hash.capture(), anyString());
        when(idempotency.replay("rater", ReviewRatingService.OPERATION, "key-1"))
                .thenReturn(Optional.of(Map.of("request_hash", hash.getValue(), "body", first.toString())));
        assertThat(put("{\"score\":3}").toString()).isEqualTo(first.toString());
        verify(ratings).upsert(anyString(), anyString(), anyInt(), any());
        assertCode(() -> put("{\"score\":4}"), 409, "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void idempotencyKeyIsRequired() {
        assertCode(() -> put("{\"score\":3}", null), 400, "BAD_REQUEST");
        assertCode(() -> put("{\"score\":3}", " "), 400, "BAD_REQUEST");
    }

    @Test
    void authorCannotRateOwnReview() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        assertCode(() -> put("{\"score\":4}"), 403, "SELF_RATING_NOT_ALLOWED");
        verify(ratings, never()).upsert(anyString(), anyString(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"score\":0}", "{\"score\":6}", "{\"score\":4.5}", "{\"score\":\"3\"}", "{\"score\":null}",
            "{\"score\":99999999999}", "{}", "[]", "{\"score\":3,\"raterId\":\"someone\"}"})
    void scoreMustBeExactlyAnIntegerFromOneToFive(String body) {
        assertCode(() -> put(body), 422, "INVALID_REVIEW_SCORE");
        verify(ratings, never()).upsert(anyString(), anyString(), anyInt(), any());
    }

    @Test
    void anonymousAndInactiveUsersCannotRate() {
        CurrentUserContext.clearForTests();
        assertCode(() -> put("{\"score\":3}"), 401, "UNAUTHENTICATED");
        CurrentUserContext.setForTests("rater", List.of("USER"));
        when(accounts.get("rater")).thenReturn(ApiResponse.success(new PostAccountClient.Account("rater", "LOCKED")));
        assertCode(() -> put("{\"score\":3}"), 403, "PERMISSION_DENIED");
    }

    @Test
    void blockedRaterIsForbiddenAndHiddenReviewIsNotFound() {
        when(relationships.get("author", "rater")).thenReturn(new PostRelationshipClient.Relationship(true, false));
        assertCode(() -> put("{\"score\":3}"), 403, "PERMISSION_DENIED");

        when(posts.find("review")).thenReturn(Optional.of(review("FRIENDS")));
        assertCode(() -> put("{\"score\":3}"), 404, "RESOURCE_NOT_FOUND");

        // AT-06: an outsider reads a FRIENDS REVIEW anonymously but cannot rate it.
        when(relationships.get("author", "rater")).thenReturn(new PostRelationshipClient.Relationship(false, false));
        assertCode(() -> put("{\"score\":3}"), 422, "REVIEW_NOT_RATEABLE");

        var share = review("PUBLIC");
        share.put("post_type", "SHARE");
        when(posts.find("review")).thenReturn(Optional.of(share));
        assertCode(() -> put("{\"score\":3}"), 404, "RESOURCE_NOT_FOUND");

        var deleted = review("PUBLIC");
        deleted.put("publish_status", "DELETED");
        when(posts.find("review")).thenReturn(Optional.of(deleted));
        assertCode(() -> put("{\"score\":3}"), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void closedPlaceMakesReviewNotRateable() {
        when(posts.interactive("place")).thenReturn(false);
        assertCode(() -> put("{\"score\":3}"), 422, "REVIEW_NOT_RATEABLE");
    }

    @Test
    void ratingSummaryWithoutVotesHasNullAverageAndWeightOne() {
        when(ratings.summary("review")).thenReturn(Optional.of(new ReviewRatingRepository.Summary(5, 0, null, 1)));
        var guest = service.reviewRating("review", null, null);
        assertThat(guest.toString()).isEqualTo("{\"reviewId\":\"review\",\"authorScore\":5,\"communityCount\":0,"
                + "\"communityAverage\":null,\"reviewScore\":5.0,\"weight\":1.0,\"summaryVersion\":1}");
        when(ratings.ratingOf("review", "rater")).thenReturn(Optional.empty());
        assertThat(service.reviewRating("review", "rater", null).get("myScore").isNull()).isTrue();
    }

    @Test
    void relationshipLookupFailureIsServiceUnavailableNotForbidden() {
        when(relationships.get("author", "rater")).thenReturn(null);
        assertCode(() -> put("{\"score\":3}"), 503, "SERVICE_UNAVAILABLE");
    }

    @Test
    void blockedViewerCannotReadAFriendsReviewSummaryEvenInAFanpageContext() {
        when(posts.find("review")).thenReturn(Optional.of(review("FRIENDS")));
        when(fanpages.isOfficialFanpageManager("page", "place", "rater")).thenReturn(true);
        when(relationships.get("author", "rater")).thenReturn(new PostRelationshipClient.Relationship(true, false));
        assertCode(() -> service.reviewRating("review", "rater", "page"), 404, "RESOURCE_NOT_FOUND");
        // A PUBLIC review keeps the same refusal in the Fanpage context.
        when(posts.find("review")).thenReturn(Optional.of(review("PUBLIC")));
        assertCode(() -> service.reviewRating("review", "rater", "page"), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void ratingSummaryFollowsDirectReadAccess() {
        when(posts.find("review")).thenReturn(Optional.of(review("FRIENDS")));
        assertCode(() -> service.reviewRating("review", "rater", null), 404, "RESOURCE_NOT_FOUND");
        assertCode(() -> service.reviewRating("review", null, null), 404, "RESOURCE_NOT_FOUND");
        when(relationships.get("author", "rater")).thenReturn(new PostRelationshipClient.Relationship(false, true));
        assertThat(service.reviewRating("review", "rater", null).get("myScore").asInt()).isEqualTo(3);
    }

    @Test
    void guestWithFanpageContextIsRefusedBeforeAnyReviewLookup() {
        assertCode(() -> service.reviewRating("unknown", null, "page"), 401, "UNAUTHENTICATED");
        assertCode(() -> service.reviewRating("review", "", "page"), 401, "UNAUTHENTICATED");
        assertCode(() -> service.reviewRating("review", "rater", " "), 403, "PERMISSION_DENIED");
        verify(posts, never()).find(anyString());
    }

    @Test
    void fanpageContextRequiresVerifiedOfficialFanpageAndHidesMyScore() {
        when(posts.find("review")).thenReturn(Optional.of(review("FRIENDS")));
        assertCode(() -> service.reviewRating("review", null, "page"), 401, "UNAUTHENTICATED");
        assertCode(() -> service.reviewRating("review", "rater", "page"), 403, "PERMISSION_DENIED");
        when(fanpages.isOfficialFanpageManager("page", "place", "rater")).thenReturn(true);
        assertThat(service.reviewRating("review", "rater", "page").has("myScore")).isFalse();
    }

    @Test
    void placeRatingUsesWeightedLatestReviews() {
        when(scores.placeVisible("place")).thenReturn(true);
        when(scores.summaryVersion("place")).thenReturn(5L);
        when(scores.publishedReviews(List.of("place"))).thenReturn(Map.of("place", List.of(
                new ReviewScoring.ReviewInput("r1", "alice", Instant.EPOCH, "PUBLISHED", 5, 1, 3.0),
                new ReviewScoring.ReviewInput("r2", "bob", Instant.EPOCH, "PUBLISHED", 2, 0, null))));
        assertThat(service.placeRating("place").toString())
                .isEqualTo("{\"placeId\":\"place\",\"rating\":" + ReviewScoring.round(10.0 / 3) + ",\"nReview\":2,\"summaryVersion\":5}");
    }

    @Test
    void placeRatingWithoutReviewsIsNullAndUnknownPlaceIsNotFound() {
        when(scores.placeVisible("place")).thenReturn(true);
        when(scores.summaryVersion("place")).thenReturn(1L);
        when(scores.publishedReviews(List.of("place"))).thenReturn(Map.of());
        assertThat(service.placeRating("place").toString())
                .isEqualTo("{\"placeId\":\"place\",\"rating\":null,\"nReview\":0,\"summaryVersion\":1}");
        assertCode(() -> service.placeRating("missing"), 404, "PLACE_NOT_FOUND");
    }
}
