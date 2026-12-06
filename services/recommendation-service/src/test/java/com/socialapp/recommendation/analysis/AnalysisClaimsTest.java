package com.socialapp.recommendation.analysis;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** AC5: a claim is exclusive, released on request, and an abandoned one is taken over after the timeout. */
class AnalysisClaimsTest {

    /** A clock the test can move forward. */
    private static class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-01T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final MutableClock clock = new MutableClock();
    private AnalysisClaims claims;

    @BeforeEach
    void setup() {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").load().migrate();
        claims = new AnalysisClaims(new JdbcTemplate(new DriverManagerDataSource(url, "sa", "")), clock, Duration.ofMinutes(5));
    }

    @Test
    void onlyOneRequestHoldsTheClaimAtATime() {
        assertThat(claims.tryClaim("r1")).isTrue();
        assertThat(claims.tryClaim("r1")).isFalse();
        assertThat(claims.tryClaim("r2")).isTrue(); // other reviews are independent
    }

    @Test
    void releasingLetsTheNextRequestClaim() {
        claims.tryClaim("r1");
        claims.release("r1");

        assertThat(claims.tryClaim("r1")).isTrue();
    }

    @Test
    void aClaimOlderThanTheTimeoutIsTakenOverButAFreshOneIsNot() {
        claims.tryClaim("r1");

        clock.advance(Duration.ofMinutes(4));
        assertThat(claims.tryClaim("r1")).isFalse();

        clock.advance(Duration.ofMinutes(2)); // 6 minutes since the claim: its holder is presumed crashed
        assertThat(claims.tryClaim("r1")).isTrue();
        assertThat(claims.tryClaim("r1")).isFalse(); // the takeover renewed the claim
    }
}
