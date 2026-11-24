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

    /** summaryVersion changes with Community Ratings and with REVIEW edits (review_data.version). */
    public record Summary(int count, Double average, long summaryVersion) {
        public static final Summary NONE = new Summary(0, null, 1);
    }

    /**
     * Insert or replace the rater's score. Returns false when the stored score was already equal, so the caller can
     * tell a real change from a repeated request. Whether that bumps the summary version is the service's decision.
     */
    public boolean upsert(String reviewId, String raterId, int score, Instant now) {
        int changed = jdbc.update("insert into " + schema + "community_ratings as cr (review_post_id,rater_id,score,created_at,updated_at) "
                        + "values (?,?,?,?,?) on conflict (review_post_id, rater_id) "
                        + "do update set score = excluded.score, updated_at = excluded.updated_at "
                        + "where cr.score <> excluded.score",
                reviewId, raterId, score, Timestamp.from(now), Timestamp.from(now));
        return changed > 0;
    }

    /** Moves the REVIEW's rating_summary_version forward by one. */
    public void bumpSummaryVersion(String reviewId) {
        jdbc.update("update " + schema + "review_data set rating_summary_version = rating_summary_version + 1 where post_id = ?", reviewId);
    }

    public Summary summary(String reviewId) {
        return jdbc.query("select c.n, c.average, r.version + r.rating_summary_version - 1 from " + schema + "review_data r "
                        + "cross join lateral (select count(*) as n, avg(score)::float8 as average from " + schema
                        + "community_ratings where review_post_id = r.post_id) c where r.post_id = ?",
                (rs, row) -> new Summary(rs.getInt(1), rs.getObject(2) == null ? null : rs.getDouble(2), rs.getLong(3)), reviewId)
                .stream().findFirst().orElse(Summary.NONE);
    }

    public Optional<Integer> ratingOf(String reviewId, String raterId) {
        if (raterId == null || raterId.isBlank()) return Optional.empty();
        return jdbc.query("select score from " + schema + "community_ratings where review_post_id=? and rater_id=?",
                (rs, row) -> rs.getInt(1), reviewId, raterId).stream().findFirst();
    }
}
