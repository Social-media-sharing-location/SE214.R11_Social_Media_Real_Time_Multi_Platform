package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Community Ratings on REVIEWs (FR-12). Only user identities rate: the actor is always the authenticated user,
 * so a Fanpage never rates on its own and its managers rate as ordinary users.
 */
@Service
public class ReviewRatingService {
    private final PlaceLinkedPostRepository posts;
    private final ReviewRatingRepository ratings;
    private final PostAccountClient accounts;
    private final PlaceLinkedPostAccess access;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public ReviewRatingService(PlaceLinkedPostRepository posts, ReviewRatingRepository ratings,
                               PostAccountClient accounts, PlaceLinkedPostAccess access) {
        this(posts, ratings, accounts, access, Clock.systemUTC());
    }

    ReviewRatingService(PlaceLinkedPostRepository posts, ReviewRatingRepository ratings,
                        PostAccountClient accounts, PlaceLinkedPostAccess access, Clock clock) {
        this.posts = posts;
        this.ratings = ratings;
        this.accounts = accounts;
        this.access = access;
        this.clock = clock;
    }

    /** Create or replace the caller's rating; repeating it never adds a second rating. */
    @Transactional
    public Map<String, Object> rate(String reviewId, JsonNode body) {
        String actor = authenticatedActor();
        int score = validScore(body);
        var row = rateableReview(reviewId, actor);
        ratings.upsert(reviewId, actor, score, clock.instant());
        return describe(reviewId, ((Number) row.get("author_score")).intValue(), actor);
    }

    /** Remove the caller's rating; removing a missing rating is a no-op. */
    @Transactional
    public Map<String, Object> unrate(String reviewId) {
        String actor = authenticatedActor();
        var row = rateableReview(reviewId, actor);
        ratings.delete(reviewId, actor);
        return describe(reviewId, ((Number) row.get("author_score")).intValue(), actor);
    }

    /** Score block shown with a REVIEW: P, community mean, rating count and the viewer's own rating. */
    public Map<String, Object> describe(String reviewId, int authorScore, String viewer) {
        var summary = ratings.summary(reviewId);
        var result = new LinkedHashMap<String, Object>();
        result.put("reviewId", reviewId);
        result.put("authorScore", authorScore);
        result.put("communityAverage", summary.average() == null ? null : ReviewScoring.round(summary.average()));
        result.put("ratingCount", summary.count());
        result.put("score", ReviewScoring.round(ReviewScoring.reviewScore(authorScore, summary.count(), summary.average())));
        result.put("myRating", ratings.ratingOf(reviewId, viewer).orElse(null));
        return result;
    }

    static int validScore(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1 || !body.has("score")) {
            throw new PostPayloadFailure(422, "INVALID_RATING_PAYLOAD", "Body must be { \"score\": 1..5 }");
        }
        JsonNode score = body.get("score");
        if (!score.isIntegralNumber() || !score.canConvertToInt() || score.intValue() < 1 || score.intValue() > 5) {
            throw new PostPayloadFailure(422, "INVALID_RATING_SCORE", "Rating score must be an integer from 1 to 5");
        }
        return score.intValue();
    }

    private String authenticatedActor() {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) throw new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required");
        var account = accounts.get(actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Account is not active");
        }
        return actor;
    }

    private Map<String, Object> rateableReview(String reviewId, String actor) {
        var row = posts.find(reviewId).orElseThrow(PlaceLinkedPostAccess::notFound);
        if (!"REVIEW".equals(row.get("post_type")) || !"PUBLISHED".equals(row.get("publish_status"))) {
            throw PlaceLinkedPostAccess.notFound();
        }
        if (access.resolve(row, actor) == PlaceLinkedPostAccess.Mode.OWNER) {
            throw new PostPayloadFailure(403, "SELF_RATING_NOT_ALLOWED", "Authors cannot rate their own REVIEW");
        }
        if (!posts.interactive((String) row.get("place_id"))) {
            throw new PostPayloadFailure(409, "PLACE_CLOSED", "Place no longer accepts interactions");
        }
        return row;
    }
}
