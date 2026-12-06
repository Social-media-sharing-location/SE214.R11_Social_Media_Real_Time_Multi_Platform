package com.socialapp.recommendation.analysis;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AC4: migration V2 cleans a database that already holds duplicates (like the one produced by the concurrency bug).
 * It is a Java migration using plain JDBC, so no PostgreSQL-only SQL is involved and H2 exercises the real code.
 */
class CanonicalAspectMigrationTest {

    @Test
    void duplicateFreeAspectsAreMergedAndTheirReferencesRepointed() {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").target("1").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        seedDuplicates(jdbc);

        Flyway.configure().dataSource(url, "sa", "").load().migrate();

        assertThat(jdbc.queryForList("select aspect_key from canonical_aspect where official_attribute_id is null order by aspect_key",
                String.class)).containsExactly("free-a", "free-c");
        assertThat(jdbc.queryForList("select normalized_label from canonical_aspect where aspect_key = 'free-a'", String.class))
                .containsExactly("nhạc");
        // The official aspect is untouched and has no normalized label.
        assertThat(jdbc.queryForObject("select normalized_label from canonical_aspect where aspect_key = 'quiet-space'", String.class))
                .isNull();

        // review r1 mentioned both spellings: one row remains, with the mean sentiment (-0.8 and -0.4).
        assertThat(jdbc.queryForList("select sentiment from review_aspect where review_id = 'r1' and aspect_key = 'free-a'", Double.class))
                .singleElement().satisfies(sentiment -> assertThat(sentiment).isCloseTo(-0.6, org.assertj.core.data.Offset.offset(1e-9)));
        assertThat(jdbc.queryForList("select review_id from review_aspect where aspect_key = 'free-a' order by review_id", String.class))
                .containsExactly("r1", "r2");
        assertThat(jdbc.queryForObject("select count(*) from review_aspect where aspect_key = 'free-b'", Integer.class)).isZero();

        // Hidden on either spelling stays hidden; a user who only had the duplicate is moved to the survivor.
        assertThat(jdbc.queryForObject("select hidden from user_aspect_override where user_id = 'u1' and aspect_key = 'free-a'", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("select hidden from user_aspect_override where user_id = 'u2' and aspect_key = 'free-a'", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from user_aspect_override where aspect_key = 'free-b'", Integer.class)).isZero();

        // The unique constraint now rejects a second "nhạc" in any spelling that normalizes the same.
        assertThatThrownBy(() -> jdbc.update("insert into canonical_aspect(aspect_key, label, normalized_label) values (?,?,?)",
                "free-z", "Nhạc", AspectLabels.normalize("Nhạc"))).isInstanceOf(DataIntegrityViolationException.class);
    }

    private void seedDuplicates(JdbcTemplate jdbc) {
        jdbc.update("insert into canonical_aspect(aspect_key, label, official_attribute_id) values ('quiet-space','Không gian yên tĩnh','quiet-space')");
        for (List<String> aspect : List.of(List.of("free-a", "nhạc"), List.of("free-b", " Nhạc "), List.of("free-c", "giá"))) {
            jdbc.update("insert into canonical_aspect(aspect_key, label) values (?,?)", aspect.get(0), aspect.get(1));
        }
        for (String review : List.of("r1", "r2")) {
            jdbc.update("insert into review_analysis(review_id, content_hash, analyzed_at, provider, model) values (?,?,current_timestamp,'fake','m')",
                    review, "hash-" + review);
        }
        jdbc.update("insert into review_aspect(id, review_id, aspect_key, sentiment, evidence) values ('1','r1','free-a',-0.8,'nhạc to')");
        jdbc.update("insert into review_aspect(id, review_id, aspect_key, sentiment, evidence) values ('2','r1','free-b',-0.4,'Nhạc ồn')");
        jdbc.update("insert into review_aspect(id, review_id, aspect_key, sentiment, evidence) values ('3','r2','free-b',-0.5,'nhạc ồn')");
        jdbc.update("insert into user_aspect_override(user_id, aspect_key, hidden) values ('u1','free-a',false)");
        jdbc.update("insert into user_aspect_override(user_id, aspect_key, hidden) values ('u1','free-b',true)");
        jdbc.update("insert into user_aspect_override(user_id, aspect_key, hidden) values ('u2','free-b',false)");
    }
}
