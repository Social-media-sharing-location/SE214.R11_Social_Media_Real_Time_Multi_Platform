package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * PB-02 Rating operations: putCommunityRating, getReviewRating and getPlaceRating (FR-12, FR-13).
 * Only the authenticated user rates: the request has no Fanpage actor, so Fanpage managers rate as themselves.
 */
@Service
public class ReviewRatingService {
    static final String OPERATION = "PUT_COMMUNITY_RATING";

    private final PlaceLinkedPostRepository posts;
    private final ReviewRatingRepository ratings;
    private final PlaceScoreRepository scores;
    private final PostIdempotencyRepository idempotency;
    private final PostAccountClient accounts;
    private final PlaceLinkedPostAccess access;
    private final PlaceFanpageVerifier fanpages;
    private final ObjectMapper mapper;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public ReviewRatingService(PlaceLinkedPostRepository posts, ReviewRatingRepository ratings, PlaceScoreRepository scores,
                               PostIdempotencyRepository idempotency, PostAccountClient accounts,
                               PlaceLinkedPostAccess access, PlaceFanpageVerifier fanpages, ObjectMapper mapper) {
        this(posts, ratings, scores, idempotency, accounts, access, fanpages, mapper, Clock.systemUTC());
    }

    ReviewRatingService(PlaceLinkedPostRepository posts, ReviewRatingRepository ratings, PlaceScoreRepository scores,
                        PostIdempotencyRepository idempotency, PostAccountClient accounts,
                        PlaceLinkedPostAccess access, PlaceFanpageVerifier fanpages, ObjectMapper mapper, Clock clock) {
        this.posts = posts;
        this.ratings = ratings;
        this.scores = scores;
        this.idempotency = idempotency;
        this.accounts = accounts;
        this.access = access;
        this.fanpages = fanpages;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** PUT /api/reviews/{id}/community-rating: create or change the caller's score; changing never adds a rater. */
    @Transactional
    public ObjectNode putCommunityRating(String reviewId, JsonNode body, String key) {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) throw new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required");
        int score = validScore(body);
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new PostPayloadFailure(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");
        }
        var account = accounts.get(actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Account is not active");
        }
        String hash = hash(reviewId + "\n" + score);
        idempotency.lock("community-rating:" + actor + ":" + key);
        var replay = idempotency.replay(actor, OPERATION, key);
        if (replay.isPresent()) {
            if (!hash.equals(replay.get().get("request_hash"))) {
                throw new PostPayloadFailure(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another payload");
            }
            return parse((String) replay.get().get("body"));
        }
        var row = publishedReview(reviewId);
        switch (access.classify(row, actor)) {
            case OWNER -> throw new PostPayloadFailure(403, "SELF_RATING_NOT_ALLOWED", "Authors cannot rate their own REVIEW");
            case BLOCKED -> {
                // A public REVIEW is readable, so the refusal is explicit; a FRIENDS REVIEW must not be revealed.
                if (!"PUBLIC".equals(row.get("privacy"))) throw PlaceLinkedPostAccess.notFound();
                throw new PostPayloadFailure(403, "PERMISSION_DENIED", "You cannot rate this REVIEW");
            }
            case FULL -> { }
            // AT-06: an outsider who may only read a FRIENDS REVIEW anonymously cannot rate it.
            case ANONYMOUS -> throw new PostPayloadFailure(422, "REVIEW_NOT_RATEABLE", "REVIEW không thể nhận điểm");
            default -> throw PlaceLinkedPostAccess.notFound();
        }
        if (!posts.interactive((String) row.get("place_id"))) {
            throw new PostPayloadFailure(422, "REVIEW_NOT_RATEABLE", "The REVIEW's Place no longer accepts ratings");
        }
        // Only a real change (new rater or a different score) moves the summary version; a repeat does not.
        if (ratings.upsert(reviewId, actor, score, clock.instant())) ratings.bumpSummaryVersion(reviewId);
        var result = describe(reviewId, actor, true);
        idempotency.remember(actor, OPERATION, key, hash, result.toString());
        return result;
    }

    /** GET /api/reviews/{id}/rating-summary for a viewer who may read the REVIEW directly. */
    public ObjectNode reviewRating(String reviewId, String viewer, String actingFanpageId) {
        boolean personal = actingFanpageId == null;
        // Refuse a guest before any lookup, so the answer never tells apart a real REVIEW id from an unknown one.
        if (!personal) requireFanpageCaller(actingFanpageId, viewer);
        var row = publishedReview(reviewId);
        if (personal) {
            access.resolve(row, viewer);
        } else {
            requireFanpageContext(actingFanpageId, (String) row.get("place_id"), viewer);
            if (access.classify(row, viewer) == PlaceLinkedPostAccess.Mode.BLOCKED) throw PlaceLinkedPostAccess.notFound();
        }
        return describe(reviewId, viewer, personal && viewer != null && !viewer.isBlank());
    }

    /** GET /api/places/{id}/rating: weighted score of each author's latest valid REVIEW. */
    // One snapshot for the Place check, the REVIEW rows and summaryVersion, so a concurrent rating cannot split them.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ObjectNode placeRating(String placeId) {
        if (!scores.placeVisible(placeId)) throw new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found");
        var score = ReviewScoring.placeScore(scores.publishedReviews(List.of(placeId)).getOrDefault(placeId, List.of()));
        var result = mapper.createObjectNode().put("placeId", placeId);
        if (score.rating() == null) result.putNull("rating");
        else result.put("rating", score.rating());
        return result.put("nReview", score.reviewCount()).put("summaryVersion", scores.summaryVersion(placeId));
    }

    /** Verifies an actingFanpageId read context (checked against fanpage-service by {@link PlaceFanpageVerifier}). */
    void requireFanpageContext(String fanpageId, String placeId, String viewer) {
        requireFanpageCaller(fanpageId, viewer);
        if (!fanpages.isOfficialFanpageManager(fanpageId, placeId, viewer)) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Not a manager of this Place's Official Fanpage");
        }
    }

    /** The checks that need no data: a signed-in caller and a non-blank Fanpage id. */
    private void requireFanpageCaller(String fanpageId, String viewer) {
        if (viewer == null || viewer.isBlank()) throw new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required");
        if (fanpageId.isBlank()) throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Not a manager of this Place's Official Fanpage");
    }

    private ObjectNode describe(String reviewId, String viewer, boolean withMyScore) {
        // author score, ratings and version come from one statement, so a concurrent REVIEW edit cannot split them.
        var summary = ratings.summary(reviewId).orElseThrow(PlaceLinkedPostAccess::notFound);
        int authorScore = summary.authorScore();
        var result = mapper.createObjectNode().put("reviewId", reviewId).put("authorScore", authorScore)
                .put("communityCount", summary.count());
        if (summary.count() == 0 || summary.average() == null) result.putNull("communityAverage");
        else result.put("communityAverage", ReviewScoring.round(summary.average()));
        result.put("reviewScore", ReviewScoring.round(ReviewScoring.reviewScore(authorScore, summary.count(), summary.average())));
        result.put("weight", Math.round(ReviewScoring.weight(summary.count()) * 1e10) / 1e10);
        if (withMyScore) {
            var mine = ratings.ratingOf(reviewId, viewer);
            if (mine.isPresent()) result.put("myScore", mine.get());
            else result.putNull("myScore");
        }
        return result.put("summaryVersion", summary.summaryVersion());
    }

    private Map<String, Object> publishedReview(String reviewId) {
        var row = posts.find(reviewId).orElseThrow(PlaceLinkedPostAccess::notFound);
        if (!"REVIEW".equals(row.get("post_type")) || !"PUBLISHED".equals(row.get("publish_status"))) {
            throw PlaceLinkedPostAccess.notFound();
        }
        return row;
    }


    /** CommunityRatingPut: exactly { "score": integer 1..5 }. */
    static int validScore(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.has("score")) {
            throw new PostPayloadFailure(422, "INVALID_REVIEW_SCORE", "Body must be { \"score\": 1..5 }");
        }
        JsonNode score = body.get("score");
        if (!score.isIntegralNumber() || !score.canConvertToInt() || score.intValue() < 1 || score.intValue() > 5) {
            throw new PostPayloadFailure(422, "INVALID_REVIEW_SCORE", "Score must be an integer from 1 to 5");
        }
        return score.intValue();
    }

    private ObjectNode parse(String json) {
        try { return (ObjectNode) mapper.readTree(json); }
        catch (com.fasterxml.jackson.core.JsonProcessingException failure) { throw new IllegalStateException("Invalid stored response", failure); }
    }

    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
}
