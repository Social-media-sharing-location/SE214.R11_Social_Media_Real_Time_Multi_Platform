package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.repository.PlaceChangeRepository;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real PostgreSQL tests for SE214-56 data movement, idempotency, summaries and old-id lookup. */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PlaceChangePostgresTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final FanpageAuthorizationClient fanpages = mock(FanpageAuthorizationClient.class);

    private JdbcTemplate adminJdbc;
    private JdbcTemplate jdbc;
    private String schema;
    private PlaceChangeService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "se214_place_change_" + UUID.randomUUID().toString().replace("-", "");
        adminJdbc.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();

        var dataSource = new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
        var tx = new DataSourceTransactionManager(dataSource);
        var changes = new PlaceChangeRepository(jdbc, schema);
        var posts = new PlaceLinkedPostRepository(jdbc, schema);
        service = new PlaceChangeService(changes, posts, new PlaceScoreRepository(jdbc, schema),
                accounts, fanpages, mapper, tx,
                Clock.fixed(Instant.parse("2026-12-04T10:00:00Z"), ZoneOffset.UTC));
        mvc = MockMvcBuilders.standaloneSetup(new PlaceController(
                        new PlaceQueryService(new PlaceReadRepository(jdbc, schema)), mapper, service))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler())
                .build();
        when(accounts.get("admin")).thenReturn(ApiResponse.success(
                new PostAccountClient.Account("admin", "ACTIVE", List.of("ROLE_ADMIN"))));
        when(fanpages.mergeOfficialFanpage(anyString(), anyString()))
                .thenAnswer(call -> new FanpageAuthorizationClient.PlaceMergeFanpageResult(null, false));
        CurrentUserContext.setForTests("admin", List.of("ROLE_ADMIN"));
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
        if (adminJdbc != null && schema != null) adminJdbc.execute("drop schema " + schema + " cascade");
    }

    @Test
    void mergeMovesReferencesKeepsPrivacyAndOnlyCountsLatestReviewPerAuthor() throws Exception {
        seedPlaces();
        jdbc.update("insert into categories(id,name) values ('service','Service')");
        jdbc.update("insert into category_attributes(category_id,attribute_id) values ('cafe','taste'),('service','taste')");
        jdbc.update("insert into place_secondary_categories(place_id,category_id) values ('source','service')");
        insertReview("old-review", "author", "source", "2026-11-01T10:00:00Z", 1, "FRIENDS", 1);
        insertReview("new-review", "author", "target", "2026-11-10T10:00:00Z", 5, "PUBLIC", 5);
        jdbc.update("insert into posts(id,author_id,content,privacy,post_type,place_id,publish_status,published_at,edit_count,version,created_at,updated_at) "
                + "values ('share','friend-author','private content','FRIENDS','SHARE','source','PUBLISHED',?,0,1,?,?)",
                timestamp("2026-11-03T10:00:00Z"), timestamp("2026-11-03T10:00:00Z"), timestamp("2026-11-03T10:00:00Z"));
        jdbc.update("insert into place_proposals(id,proposer_id,name,primary_category_id,status,place_id) "
                + "values ('proposal','author','Cafe','cafe','APPROVED','source')");
        jdbc.update("insert into proposal_post_jobs(proposal_id,decision,place_id,actor_id) "
                + "values ('proposal','APPROVE','source','admin')");
        jdbc.update("insert into review_creation_ledger(author_id,place_id,review_post_id) "
                + "values ('author','source','old-review')");
        jdbc.update("insert into fanpage_review_replies(id,review_post_id,place_id,fanpage_id,responder_user_id,content) "
                + "values ('reply','old-review','source','page','manager','Thanks')");
        jdbc.update("insert into place_rating_summary(place_id,rating,review_count) values ('source',1,1),('target',5,1)");

        JsonNode body = mapper.readTree("{\"targetPlaceId\":\"target\",\"reason\":\"Duplicate records\"}");
        JsonNode result = service.merge("source", body, "merge-1");

        assertThat(result.path("recordStatus").asText()).isEqualTo("MERGED");
        assertThat(jdbc.queryForObject("select record_status from places where id='source'", String.class)).isEqualTo("MERGED");
        assertThat(jdbc.queryForObject("select merged_into_place_id from places where id='source'", String.class)).isEqualTo("target");
        assertThat(jdbc.queryForObject("select count(*) from posts where place_id='target'", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select privacy from posts where id='share'", String.class)).isEqualTo("FRIENDS");
        assertThat(jdbc.queryForObject("select place_id from place_proposals where id='proposal'", String.class)).isEqualTo("target");
        assertThat(jdbc.queryForObject("select place_id from proposal_post_jobs where proposal_id='proposal'", String.class)).isEqualTo("target");
        assertThat(jdbc.queryForObject("select place_id from review_creation_ledger where review_post_id='old-review'", String.class)).isEqualTo("target");
        assertThat(jdbc.queryForObject("select place_id from fanpage_review_replies where id='reply'", String.class)).isEqualTo("target");
        assertThat(jdbc.queryForObject("select count(*) from place_secondary_categories where place_id='target' and category_id='service'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from place_rating_summary where place_id='source'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select rating from place_rating_summary where place_id='target'", Double.class)).isEqualTo(5.0);
        assertThat(jdbc.queryForObject("select review_count from place_rating_summary where place_id='target'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select respondents from place_attribute_summary where place_id='target' and attribute_id='taste'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select average_score from place_attribute_summary where place_id='target' and attribute_id='taste'", Double.class)).isEqualTo(5.0);
        assertThat(jdbc.queryForObject("select count(*) from place_change_audit where action='MERGE' and source_place_id='source'", Integer.class)).isEqualTo(1);
        assertThat(new PlaceReadRepository(jdbc, schema).findVisibleById("source").orElseThrow().mergedIntoPlaceId()).isEqualTo("target");

        JsonNode replay = service.merge("source", body, "merge-1");
        assertThat(replay.path("sourcePlaceId").asText()).isEqualTo("source");
        assertThat(replay.path("targetPlaceId").asText()).isEqualTo("target");
        assertThat(replay.path("reviews").asInt()).isEqualTo(1);
        JsonNode changedBody = mapper.readTree("{\"targetPlaceId\":\"target\",\"reason\":\"different\"}");
        assertThatThrownBy(() -> service.merge("source", changedBody, "merge-1"))
                .isInstanceOf(PostPayloadFailure.class)
                .extracting(failure -> ((PostPayloadFailure) failure).code())
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void concurrentSameKeyRequestsCommitOnlyOneMergeAndReplaySameResult() throws Exception {
        seedPlaces();
        JsonNode body = mapper.readTree("{\"targetPlaceId\":\"target\",\"reason\":\"Duplicate records\"}");
        var executor = Executors.newFixedThreadPool(2);
        try {
            List<Callable<JsonNode>> calls = List.of(
                    () -> mergeAsAdmin(body),
                    () -> mergeAsAdmin(body));
            var futures = executor.invokeAll(calls);
            assertThat(futures.get(0).get().path("mergedIntoPlaceId").asText()).isEqualTo("target");
            assertThat(futures.get(1).get().path("mergedIntoPlaceId").asText()).isEqualTo("target");
        } finally {
            executor.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from place_change_audit where request_key='concurrent-key'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from post_idempotency where operation='PLACE_MERGE' and request_key='concurrent-key'", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsUnauthenticatedAndInactiveAdministratorsBeforeOpeningPlaceChangeTransaction() throws Exception {
        seedPlaces();
        JsonNode body = mapper.readTree("{\"targetPlaceId\":\"target\",\"reason\":\"Duplicate records\"}");
        CurrentUserContext.clearForTests();
        assertThatThrownBy(() -> service.merge("source", body, "no-auth"))
                .isInstanceOf(PostPayloadFailure.class)
                .extracting(failure -> ((PostPayloadFailure) failure).status()).isEqualTo(401);

        CurrentUserContext.setForTests("admin", List.of("ROLE_ADMIN"));
        when(accounts.get("admin")).thenReturn(ApiResponse.success(
                new PostAccountClient.Account("admin", "SUSPENDED", List.of("ROLE_ADMIN"))));
        assertThatThrownBy(() -> service.merge("source", body, "inactive-admin"))
                .isInstanceOf(PostPayloadFailure.class)
                .extracting(failure -> ((PostPayloadFailure) failure).status()).isEqualTo(403);
        assertThat(jdbc.queryForObject("select record_status from places where id='source'", String.class)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from place_change_audit", Integer.class)).isZero();
    }

    private JsonNode mergeAsAdmin(JsonNode body) {
        CurrentUserContext.setForTests("admin", List.of("ROLE_ADMIN"));
        try {
            return service.merge("source", body, "concurrent-key");
        } finally {
            CurrentUserContext.clearForTests();
        }
    }

    @Test
    void documentedMergeAndRelocationRoutesBindRequestAndIdempotencyHeader() throws Exception {
        seedPlaces();
        mvc.perform(post("/api/places/source/merge")
                        .header("Idempotency-Key", "http-merge")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetPlaceId\":\"target\",\"reason\":\"Duplicate records\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mergedIntoPlaceId").value("target"));

        mvc.perform(post("/api/places/target/relocate")
                        .header("Idempotency-Key", "http-relocate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"location":{"address":"9 New Street","latitude":10.75,"longitude":106.7},"reason":"Business moved"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.newPlaceId").isNotEmpty())
                .andExpect(jsonPath("$.data.sourceBusinessStatus").value("RELOCATED"));
    }

    @Test
    void rejectsDifferentAddressesWithoutChangingEitherPlace() throws Exception {
        seedPlaces();
        jdbc.update("update places set address='2 Different Street' where id='target'");
        JsonNode body = mapper.readTree("{\"targetPlaceId\":\"target\",\"reason\":\"Possibly similar\"}");

        assertThatThrownBy(() -> service.merge("source", body, "merge-address"))
                .isInstanceOf(PostPayloadFailure.class)
                .extracting(failure -> ((PostPayloadFailure) failure).code())
                .isEqualTo("PLACE_ADDRESSES_DIFFER");
        assertThat(jdbc.queryForObject("select record_status from places where id='source'", String.class)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from place_change_audit", Integer.class)).isZero();
    }

    @Test
    void relocationCreatesAnIndependentPlaceAndKeepsHistoricalScoreAtOldId() throws Exception {
        seedPlaces();
        insertReview("old-review", "author", "source", "2026-11-01T10:00:00Z", 4, "PUBLIC", 4);
        jdbc.update("insert into place_rating_summary(place_id,rating,review_count) values ('source',4,1)");
        JsonNode body = mapper.readTree("""
                {"location":{"address":"9 New Street","latitude":10.75,"longitude":106.7},"reason":"Business moved"}
                """);

        JsonNode result = service.relocate("source", body, "relocate-1");
        String newId = result.path("newPlaceId").asText();

        assertThat(jdbc.queryForObject("select business_status from places where id='source'", String.class)).isEqualTo("RELOCATED");
        assertThat(jdbc.queryForObject("select relocated_to_place_id from places where id='source'", String.class)).isEqualTo(newId);
        assertThat(jdbc.queryForObject("select record_status from places where id=?", String.class, newId)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from posts where place_id='source'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from place_rating_summary where place_id=?", Integer.class, newId)).isZero();
        assertThat(jdbc.queryForObject("select action from place_change_audit where request_key='relocate-1'", String.class)).isEqualTo("RELOCATE");
        assertThat(new PlaceReadRepository(jdbc, schema).findVisibleById("source").orElseThrow().relocatedToPlaceId()).isEqualTo(newId);
        assertThat(service.relocate("source", body, "relocate-1")).isEqualTo(result);

        // #230: PATCH on a RELOCATED place must fail with 409 PLACE_STATE_CONFLICT
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/places/source")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessStatus\":\"ACTIVE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_STATE_CONFLICT"));
        assertThat(jdbc.queryForObject("select business_status from places where id='source'", String.class)).isEqualTo("RELOCATED");
    }

    private void seedPlaces() {
        jdbc.update("insert into attribute_definitions(id,name) values ('taste','Taste') on conflict (id) do nothing");
        jdbc.update("insert into places(id,name,primary_category_id,address) values ('source','Cafe old','cafe','1 Main Street'),('target','Cafe','cafe','1 Main Street')");
    }

    private void insertReview(String id, String author, String place, String publishedAt,
                              int score, String privacy, int attributeScore) {
        Instant published = Instant.parse(publishedAt);
        jdbc.update("insert into posts(id,author_id,content,privacy,post_type,place_id,publish_status,published_at,version,created_at,updated_at) "
                        + "values (?,?,?,?,'REVIEW',?,'PUBLISHED',?,1,?,?)",
                id, author, "review", privacy, place, java.sql.Timestamp.from(published),
                java.sql.Timestamp.from(published), java.sql.Timestamp.from(published));
        jdbc.update("insert into review_data(post_id,author_score) values (?,?)", id, score);
        jdbc.update("insert into review_attribute_answers(review_post_id,attribute_id,score) values (?, 'taste', ?)", id, attributeScore);
    }

    private static java.sql.Timestamp timestamp(String instant) {
        return java.sql.Timestamp.from(Instant.parse(instant));
    }
}
