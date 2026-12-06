package com.socialapp.recommendation.analysis;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Atomic "I am analysing this review" marker, so concurrent requests never both pay for the same AI call.
 *
 * <p>{@link #tryClaim}: insert a row keyed by review id. The primary key lets exactly one inserter win. A loser may
 * still take the claim over, but only if the holder is older than the timeout (it crashed): the conditional UPDATE is
 * atomic, so two takers cannot both succeed. Plain JDBC statements, portable to H2 for tests.
 */
@Component
public class AnalysisClaims {

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration timeout;

    public AnalysisClaims(JdbcTemplate jdbc, Clock clock,
                          @Value("${taste.analysis-claim-timeout:PT5M}") Duration timeout) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.timeout = timeout;
    }

    public boolean tryClaim(String reviewId) {
        Instant now = clock.instant();
        try {
            jdbc.update("insert into analysis_claim(review_id, claimed_at) values (?, ?)", reviewId, Timestamp.from(now));
            return true;
        } catch (DuplicateKeyException alreadyClaimed) {
            return jdbc.update("update analysis_claim set claimed_at = ? where review_id = ? and claimed_at < ?",
                    Timestamp.from(now), reviewId, Timestamp.from(now.minus(timeout))) == 1;
        }
    }

    public void release(String reviewId) {
        jdbc.update("delete from analysis_claim where review_id = ?", reviewId);
    }
}
