package com.socialapp.post.service;

import com.socialapp.post.repository.PlaceScoreRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class ReviewRatingPostgresTest {
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String schema;
    private ReviewRatingRepository ratings;
    private PlaceScoreRepository scores;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "rating_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
        ratings = new ReviewRatingRepository(jdbc, schema);
        scores = new PlaceScoreRepository(jdbc, schema);
        jdbc.update("insert into places(id,name,primary_category_id) values ('place','Cafe','cafe')");
    }

    @AfterEach
    void cleanup() {
        if (schema != null) admin.execute("drop schema " + schema + " cascade");
    }

    private void review(String id, String author, int days, String status, int score) {
        jdbc.update("insert into posts(id,author_id,content,privacy,post_type,place_id,publish_status,published_at,version,created_at,updated_at) "
                        + "values (?,?,'x','PUBLIC','REVIEW','place',?,?,1,?,?)", id, author, status,
                Timestamp.from(now.plusSeconds(days * 86_400L)), Timestamp.from(now), Timestamp.from(now));
        jdbc.update("insert into review_data(post_id,author_score) values (?,?)", id, score);
    }

    /** Mirrors ReviewRatingService: the summary version moves only when the upsert really changed a row. */
    private boolean rate(String reviewId, String rater, int score) {
        boolean changed = ratings.upsert(reviewId, rater, score, now);
        if (changed) ratings.bumpSummaryVersion(reviewId);
        return changed;
    }

    @Test
    void upsertKeepsOneRatingPerRaterAndVersionsOnlyRealChanges() {
        review("old", "alice", 0, "PUBLISHED", 3);
        review("new", "alice", 40, "PUBLISHED", 5);
        assertThat(ratings.summary("new")).contains(new ReviewRatingRepository.Summary(5, 0, null, 1));
        assertThat(scores.summaryVersion("place")).isEqualTo(3);
        assertThat(rate("new", "rater", 1)).isTrue();
        assertThat(rate("new", "rater", 3)).isTrue();
        assertThat(rate("new", "rater", 3)).isFalse();
        assertThat(ratings.summary("new")).contains(new ReviewRatingRepository.Summary(5, 1, 3.0, 3));
        assertThat(ratings.ratingOf("new", "rater")).contains(3);
        assertThat(scores.summaryVersion("place")).isEqualTo(5);

        var score = ReviewScoring.placeScore(scores.publishedReviews(List.of("place")).get("place"));
        assertThat(score).isEqualTo(new ReviewScoring.PlaceScore(4.0, 1));

        jdbc.update("update posts set publish_status='DELETED' where id='new'");
        score = ReviewScoring.placeScore(scores.publishedReviews(List.of("place")).get("place"));
        assertThat(score).isEqualTo(new ReviewScoring.PlaceScore(3.0, 1));
        assertThat(scores.summaryVersion("place")).isEqualTo(6);
        assertThat(scores.placeVisible("place")).isTrue();
        assertThat(scores.placeVisible("missing")).isFalse();
    }

    @Test
    void idempotencyKeyStoresAndReplaysTheSameResponseOnRealPostgres() {
        var idempotency = new PostIdempotencyRepository(jdbc, schema);
        assertThat(idempotency.replay("rater", "PUT_COMMUNITY_RATING", "key-1")).isEmpty();
        idempotency.lock("community-rating:rater:key-1");
        idempotency.remember("rater", "PUT_COMMUNITY_RATING", "key-1", "hash-1", "{\"reviewId\":\"new\",\"myScore\":3}");
        var replay = idempotency.replay("rater", "PUT_COMMUNITY_RATING", "key-1");
        assertThat(replay).isPresent();
        assertThat(replay.get().get("request_hash")).isEqualTo("hash-1");
        assertThat((String) replay.get().get("body")).contains("\"reviewId\"").contains("\"myScore\"");
        assertThat(idempotency.replay("other", "PUT_COMMUNITY_RATING", "key-1")).isEmpty();
        assertThat(idempotency.replay("rater", "PUT_COMMUNITY_RATING", "key-2")).isEmpty();
    }
}
