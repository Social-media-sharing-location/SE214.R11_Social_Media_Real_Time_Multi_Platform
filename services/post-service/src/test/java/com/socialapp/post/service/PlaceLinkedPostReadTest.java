package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlaceLinkedPostReadTest {
    private final PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
    private final ReviewRatingRepository ratingRows = mock(ReviewRatingRepository.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private PlaceLinkedPostService service;

    @BeforeEach
    void setup() {
        var access = new PlaceLinkedPostAccess(relationships);
        service = new PlaceLinkedPostService(posts, mock(PostMediaClient.class), accounts, relationships,
                new ObjectMapper(), Clock.fixed(Instant.parse("2026-11-21T00:00:00Z"), ZoneOffset.UTC));
        service.setAccess(access);
        service.setRatings(new ReviewRatingService(posts, ratingRows, accounts, access));
        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, false));
        when(posts.find("review")).thenReturn(Optional.of(row("PUBLIC")));
        when(posts.interactive("place")).thenReturn(true);
        when(posts.mediaUrls("review")).thenReturn(List.of());
        when(posts.attributes("review")).thenReturn(List.of());
        when(ratingRows.summary("review")).thenReturn(new ReviewRatingRepository.Summary(3, 4.0));
        when(ratingRows.ratingOf("review", "viewer")).thenReturn(Optional.of(4));
    }

    static Map<String, Object> row(String visibility) {
        var row = new HashMap<String, Object>();
        row.put("id", "review");
        row.put("author_id", "author");
        row.put("post_type", "REVIEW");
        row.put("privacy", visibility);
        row.put("place_id", "place");
        row.put("publish_status", "PUBLISHED");
        row.put("published_at", Timestamp.from(Instant.parse("2026-11-01T00:00:00Z")));
        row.put("author_score", (short) 2);
        row.put("content", "Nice");
        return row;
    }

    private JsonNode read(String viewer) {
        return service.read("review", viewer).orElseThrow();
    }

    @Test
    void reviewBlockCarriesCommunityScoreAndViewerRating() {
        var review = read("viewer").path("review");
        assertThat(review.path("authorScore").asInt()).isEqualTo(2);
        assertThat(review.path("ratingCount").asInt()).isEqualTo(3);
        assertThat(review.path("communityAverage").asDouble()).isEqualTo(4.0);
        assertThat(review.path("score").asDouble()).isEqualTo(3.0);
        assertThat(review.path("myRating").asInt()).isEqualTo(4);
        assertThat(review.has("reviewId")).isFalse();
        assertThat(read("viewer").path("permissions").path("canRate").asBoolean()).isTrue();
    }

    @Test
    void authorAnonymousViewerAndClosedPlaceCannotRate() {
        assertThat(read("author").path("permissions").path("canRate").asBoolean()).isFalse();
        assertThat(read(null).path("permissions").path("canRate").asBoolean()).isFalse();
        assertThat(read(null).path("review").path("myRating").isNull()).isTrue();
        when(posts.interactive("place")).thenReturn(false);
        assertThat(read("viewer").path("permissions").path("canRate").asBoolean()).isFalse();
    }
}
