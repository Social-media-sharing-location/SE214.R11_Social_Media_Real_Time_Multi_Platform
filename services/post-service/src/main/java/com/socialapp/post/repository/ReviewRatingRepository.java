package com.socialapp.post.repository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/** Community Ratings: one effective score per (rater, REVIEW), kept by the unique key and an upsert. */
@Repository
public class ReviewRatingRepository {
    private final JdbcTemplate jdbc;
    private final String schema;

    public ReviewRatingRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    public record Summary(int count, Double average) {
        public static final Summary NONE = new Summary(0, null);
    }

    /** Insert or replace the rater's score; replaying the same request leaves the row count unchanged. */
    public void upsert(String reviewId, String raterId, int score, Instant now) {
        jdbc.update("insert into " + schema + "community_ratings(review_post_id,rater_id,score,created_at,updated_at) "
                        + "values (?,?,?,?,?) on conflict (review_post_id, rater_id) "
                        + "do update set score = excluded.score, updated_at = excluded.updated_at",
                reviewId, raterId, score, Timestamp.from(now), Timestamp.from(now));
    }

    public boolean delete(String reviewId, String raterId) {
        return jdbc.update("delete from " + schema + "community_ratings where review_post_id=? and rater_id=?", reviewId, raterId) > 0;
    }

    public Summary summary(String reviewId) {
        return jdbc.query("select count(*), avg(score)::float8 from " + schema + "community_ratings where review_post_id=?",
                (rs, row) -> new Summary(rs.getInt(1), rs.getObject(2) == null ? null : rs.getDouble(2)), reviewId)
                .stream().findFirst().orElse(Summary.NONE);
    }

    public Optional<Integer> ratingOf(String reviewId, String raterId) {
        if (raterId == null || raterId.isBlank()) return Optional.empty();
        return jdbc.query("select score from " + schema + "community_ratings where review_post_id=? and rater_id=?",
                (rs, row) -> rs.getInt(1), reviewId, raterId).stream().findFirst();
    }
}
