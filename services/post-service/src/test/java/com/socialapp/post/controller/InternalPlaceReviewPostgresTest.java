package com.socialapp.post.controller;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SE214-66: who had a published REVIEW at a Place when an Official Fanpage took it over (real PostgreSQL). */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class InternalPlaceReviewPostgresTest {
    private final Instant takeover = Instant.parse("2026-12-01T03:00:00Z");
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String schema;
    private InternalPlaceReviewController controller;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "place_review_authors_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
        controller = new InternalPlaceReviewController(new PlaceLinkedPostRepository(jdbc, schema));
        jdbc.update("insert into places(id,name,primary_category_id) values ('place','Cafe','cafe')");
        jdbc.update("insert into places(id,name,primary_category_id) values ('other','Cafe 2','cafe')");
    }

    @AfterEach
    void cleanup() {
        if (schema != null) admin.execute("drop schema " + schema + " cascade");
    }

    private void published(String id, String author, String type, String place, Instant at) {
        jdbc.update("insert into posts(id,author_id,privacy,post_type,place_id,publish_status,published_at,edit_count,version,created_at,updated_at) "
                        + "values (?,?,'PUBLIC',?,?,'PUBLISHED',?,?,1,?,?)", id, author, type, place, Timestamp.from(at),
                "SHARE".equals(type) ? 0 : null, Timestamp.from(at), Timestamp.from(at));
        if ("REVIEW".equals(type)) jdbc.update("insert into review_data(post_id,author_score) values (?,4)", id);
    }

    @Test
    void listsEachAuthorOfAPublishedReviewAtThePlaceUpToTheTakeover() {
        published("r1", "an", "REVIEW", "place", takeover.minusSeconds(86400));
        published("r2", "an", "REVIEW", "place", takeover.minusSeconds(3600));
        published("r3", "binh", "REVIEW", "place", takeover);
        published("s1", "chi", "SHARE", "place", takeover.minusSeconds(60));
        published("r4", "dung", "REVIEW", "other", takeover.minusSeconds(60));
        published("r5", "em", "REVIEW", "place", takeover.plusSeconds(1));
        published("r6", "giang", "REVIEW", "place", takeover.minusSeconds(60));
        jdbc.update("update posts set publish_status='DELETED' where id='r6'");

        assertThat(controller.reviewAuthors("place", takeover.toString())).containsExactly("an", "binh");
        assertThat(controller.reviewAuthors("other", takeover.toString())).containsExactly("dung");
        assertThat(controller.reviewAuthors("missing", takeover.toString())).isEmpty();
        // Listing authors changes nothing: the REVIEWs keep their original author.
        assertThat(jdbc.queryForList("select author_id from posts where id in ('r1','r2','r3') order by id", String.class))
                .containsExactly("an", "an", "binh");
    }

    @Test
    void pendingOrDiscardedReviewsAreNotCounted() {
        jdbc.update("insert into place_proposals(id,proposer_id,name,primary_category_id) values ('proposal','an','New','cafe')");
        jdbc.update("insert into posts(id,author_id,privacy,post_type,place_proposal_id,publish_status,version,created_at,updated_at) "
                + "values ('pending','an','PUBLIC','REVIEW','proposal','PENDING_PLACE',1,?,?)", Timestamp.from(takeover), Timestamp.from(takeover));

        assertThat(controller.reviewAuthors("place", takeover.toString())).isEmpty();
    }

    @Test
    void malformedTimeIsRejected() {
        assertThatThrownBy(() -> controller.reviewAuthors("place", "yesterday")).isInstanceOf(BadRequestException.class);
    }
}
