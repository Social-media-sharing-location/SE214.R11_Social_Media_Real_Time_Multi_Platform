package com.socialapp.post.service;

import com.socialapp.post.repository.PostAudienceRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PostAudiencePostgresTest {
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String schema;
    private PostAudienceRepository audience;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "audience_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
        audience = new PostAudienceRepository(jdbc, schema);
        jdbc.update("insert into places(id,name,primary_category_id) values ('place','Cafe','cafe')");
    }

    @AfterEach
    void cleanup() {
        if (schema != null) admin.execute("drop schema " + schema + " cascade");
    }

    private void review(String id, int days, String status) {
        jdbc.update("insert into posts(id,author_id,content,privacy,post_type,place_id,publish_status,published_at,version,created_at,updated_at) "
                        + "values (?,'author','x','FRIENDS','REVIEW','place',?,?,1,?,?)", id, status,
                Timestamp.from(now.plusSeconds(days * 86_400L)), Timestamp.from(now), Timestamp.from(now));
        jdbc.update("insert into review_data(post_id,author_score) values (?,5)", id);
    }

    @Test
    void visibilityUpgradeBumpsVersionButNotEditsAndPlaceListIsNewestPublishedFirst() {
        review("old", 0, "PUBLISHED");
        review("new", 40, "PUBLISHED");
        review("gone", 50, "DELETED");
        assertThat(audience.lockTyped("new")).hasValueSatisfying(row -> assertThat(row)
                .containsEntry("privacy", "FRIENDS").containsEntry("effective_version", 1L).containsEntry("record_status", "ACTIVE"));
        audience.upgradeVisibility("new", "PUBLIC", now);
        assertThat(jdbc.queryForMap("select p.privacy, p.version, r.edit_count, r.version as rv from posts p "
                + "join review_data r on r.post_id = p.id where p.id = 'new'"))
                .containsEntry("privacy", "PUBLIC").containsEntry("version", 2L).containsEntry("edit_count", 0).containsEntry("rv", 2L);
        assertThat(audience.lockTyped("new")).hasValueSatisfying(row -> assertThat(row).containsEntry("effective_version", 2L));
        assertThat(audience.placeVisible("place")).isTrue();
        assertThat(audience.countPublished("place")).isEqualTo(2);
        assertThat(audience.published("place", 1, 0)).extracting(row -> row.get("id")).containsExactly("new");
        assertThat(audience.published("place", 10, 1)).extracting(row -> row.get("id")).containsExactly("old");
    }
}
