package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.post.client.FanpageAmenitiesClient;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.controller.InternalPostAccessController;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.controller.PostAudienceController;
import com.socialapp.post.controller.PostController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.controller.ReviewController;
import com.socialapp.post.controller.ReviewRatingController;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import com.socialapp.post.repository.PostAudienceRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import com.socialapp.post.repository.PostRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.flywaydb.core.Flyway;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-40 (Issue #81) — End-to-end Gate G3 acceptance tests on real PostgreSQL (Flyway V1–V6_1 + Hibernate validate)
 * across PostController, PlaceController, ReviewController, ReviewRatingController, PostAudienceController,
 * and InternalPostAccessController.
 *
 * <ul>
 *   <li>AC1 (AT-10..AT-14, AT-24): P = A when n = 0, 50/50 formula when n >= 1, log2 weight, no intermediate rounding,
 *       latest REVIEW per author, and immediate fallback on deletion.</li>
 *   <li>AC2 (AT-12..AT-22): 30-day REVIEW cooldown (ledger-backed across delete), max 2 REVIEW edits, no-op edit,
 *       concurrent edit / optimistic locking &amp; idempotency replay, and Community Rating self-vote enforcement.</li>
 *   <li>AC3 (AT-06..AT-09, AT-25..AT-30, AT-37): 12 SRS §6.1 attributes, strict >50% threshold, 5+2 cap vs expanded=true,
 *       no implicit score 3, fallback on delete, Phase 1 Place filter, full privacy matrix across Guest/Stranger/
 *       Follow-only/Blocked/Friend/Author/Official Fanpage, visibility upgrade, and PERMANENTLY_CLOSED Place.</li>
 * </ul>
 */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class G3GateAcceptancePostgresTest {

    private static final String PLACE_P = "g3-place-p";
    private static final String PLACE_Q = "g3-place-q";

    private static final String AUTHOR = "g3-author";
    private static final String FRIEND = "g3-friend";
    private static final String FOLLOW_ONLY = "g3-follower";
    private static final String STRANGER = "g3-stranger";
    private static final String BLOCKED = "g3-blocked";
    private static final String MANAGER_P = "g3-manager-p";
    private static final String MANAGER_Q = "g3-manager-q";
    private static final String FANPAGE_P = "g3-fanpage-p";
    private static final String FANPAGE_Q = "g3-fanpage-q";
    private static final String ADMIN = "g3-admin";

    private static final String REVIEW_MEDIA_ID = "g3-media-rev-1";
    private static final String REVIEW_MEDIA_URL = "/api/media/g3-media-rev-1/content/media.jpg";
    private static final String SHARE_MEDIA_ID = "g3-media-shr-1";
    private static final String SHARE_MEDIA_URL = "/api/media/g3-media-shr-1/content/media.jpg";

    private final ObjectMapper mapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-09-01T10:00:00Z"));

    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PostMediaClient postMedia = mock(PostMediaClient.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final UserServiceClient userService = mock(UserServiceClient.class);
    private final FanpageAuthorizationClient fanpageAuth = mock(FanpageAuthorizationClient.class);
    private final FanpageAmenitiesClient fanpageAmenities = mock(FanpageAmenitiesClient.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);

    private String url;
    private String user;
    private String password;
    private JdbcTemplate adminJdbc;
    private JdbcTemplate jdbc;
    private String schema;
    private SessionFactory hibernate;
    private Session session;
    private PlaceLinkedPostService placePosts;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        url = System.getenv("POST_TEST_POSTGRES_URL");
        user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "se214_40_g3_" + UUID.randomUUID().toString().replace("-", "");
        adminJdbc.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();

        var dataSource = new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
        var txManager = new DataSourceTransactionManager(dataSource);
        var txTemplate = new TransactionTemplate(txManager);

        var postRepo = new PlaceLinkedPostRepository(jdbc, schema);
        var idempotencyRepo = new PostIdempotencyRepository(jdbc, schema);
        var ratingRepo = new ReviewRatingRepository(jdbc, schema);
        var scoreRepo = new PlaceScoreRepository(jdbc, schema);
        var audienceRepo = new PostAudienceRepository(jdbc, schema);
        var readRepo = new PlaceReadRepository(jdbc, schema);

        var fanpageVerifier = new PlaceFanpageVerifier(fanpageAuth);
        var access = new PlaceLinkedPostAccess(relationships, fanpageVerifier);

        var rawPlacePosts = new PlaceLinkedPostService(postRepo, postMedia, accounts, relationships, mapper, clock, txTemplate);
        rawPlacePosts.setAccess(access);
        placePosts = transactional(rawPlacePosts, txManager);

        var ratingService = transactional(
                new ReviewRatingService(postRepo, ratingRepo, scoreRepo, idempotencyRepo, accounts, access, mapper, clock),
                txManager);
        var audienceService = transactional(
                new PostAudienceService(audienceRepo, idempotencyRepo, placePosts, access, accounts, mapper, clock),
                txManager);
        when(fanpageAmenities.getPlacesByAmenities(List.of("wifi")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(List.of("wifi"), List.of(PLACE_P)));
        var placeQueryService = transactional(new PlaceQueryService(readRepo, fanpageAmenities), txManager);

        hibernate = new Configuration()
                .addAnnotatedClass(Post.class)
                .setPhysicalNamingStrategy(new CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", url)
                .setProperty("hibernate.connection.username", user)
                .setProperty("hibernate.connection.password", password)
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory();
        session = hibernate.openSession();
        var jpaPostRepo = new JpaRepositoryFactory(session).getRepository(PostRepository.class);
        var postService = new PostService(jpaPostRepo, kafka, userService, fanpageAuth);
        ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
        ReflectionTestUtils.setField(postService, "placeLinkedPosts", postRepo);

        mvc = MockMvcBuilders.standaloneSetup(
                        new PostController(postService, mapper, placePosts),
                        new PlaceController(placeQueryService, mapper),
                        new ReviewController(placePosts),
                        new ReviewRatingController(ratingService),
                        new PostAudienceController(audienceService),
                        new InternalPostAccessController(postService))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler())
                .setMessageConverters(
                        new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new HeaderAuthFilter(), new ClearSessionFilter(session))
                .build();

        when(accounts.get(anyString())).thenAnswer(call ->
                ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(kafka.send(anyString(), anyString(), any())).thenReturn(CompletableFuture.completedFuture(null));

        // Relationships relative to AUTHOR:
        // - FRIEND: ACCEPTED friend
        // - FOLLOW_ONLY / STRANGER: not friends, not blocked
        // - BLOCKED: blocked
        // - MANAGER_P: NOT a personal friend (proves Official Fanpage read comes from branch verification)
        // - MANAGER_Q: IS a personal friend (proves wrong-place Fanpage context is still rejected with 403)
        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, false));
        when(relationships.get(AUTHOR, FRIEND)).thenReturn(new PostRelationshipClient.Relationship(false, true));
        when(relationships.get(AUTHOR, MANAGER_Q)).thenReturn(new PostRelationshipClient.Relationship(false, true));
        when(relationships.get(AUTHOR, BLOCKED)).thenReturn(new PostRelationshipClient.Relationship(true, false));
        when(userService.getFriendIds(AUTHOR)).thenReturn(List.of(FRIEND, MANAGER_Q));

        when(fanpageAuth.isOfficialFanpage(FANPAGE_P, PLACE_P)).thenReturn(true);
        when(fanpageAuth.canManagePosts(FANPAGE_P, MANAGER_P)).thenReturn(true);
        when(fanpageAuth.isOfficialFanpage(FANPAGE_Q, PLACE_Q)).thenReturn(true);
        when(fanpageAuth.canManagePosts(FANPAGE_Q, MANAGER_Q)).thenReturn(true);

        doReturn(ApiResponse.success(new PostMediaClient.Media(REVIEW_MEDIA_ID, AUTHOR, REVIEW_MEDIA_URL, "image/jpeg")))
                .when(postMedia).get(REVIEW_MEDIA_ID);
        doReturn(ApiResponse.success(new PostMediaClient.Media(SHARE_MEDIA_ID, AUTHOR, SHARE_MEDIA_URL, "image/jpeg")))
                .when(postMedia).get(SHARE_MEDIA_ID);

        jdbc.update("insert into places(id,name,primary_category_id,address,latitude,longitude) values "
                + "('g3-place-p','Cà Phê G3 P','cafe','268 Lý Thường Kiệt, Q10',10.7735,106.6598),"
                + "('g3-place-q','Cà Phê G3 Q','cafe','10 Nguyễn Huệ, Q1',10.7740,106.7030)");
    }

    @AfterEach
    void cleanup() {
        CurrentUserContext.clearForTests();
        if (session != null) session.close();
        if (hibernate != null) hibernate.close();
        if (adminJdbc != null && schema != null) adminJdbc.execute("drop schema " + schema + " cascade");
    }

    // -------------------------------------------------------------------------
    // AC1 (AT-10..AT-14, AT-24): Rating formula P=A (n=0), 50/50 (n>=1), log2 weight, no intermediate rounding
    // -------------------------------------------------------------------------
    @Test
    void ac1_ratingFormulaMatchesReferenceValuesAndUpdateKeepsRaterCount() throws Exception {
        // Author 1 creates REVIEW with A = 5, n = 0 -> P = 5.0, w = 1.0, C = null, R = 5.0.
        String review1 = createReview("author-1", PLACE_P, "PUBLIC", 5, Map.of(), List.of(), "ac1-r1");
        JsonNode n0 = data(mvc.perform(get("/api/reviews/" + review1 + "/rating-summary"))
                .andExpect(status().isOk()));
        assertThat(n0.path("authorScore").asInt()).isEqualTo(5);
        assertThat(n0.path("communityCount").asInt()).isZero();
        assertThat(n0.get("communityAverage").isNull()).isTrue();
        assertThat(n0.path("reviewScore").asDouble()).isEqualTo(5.0);
        assertThat(n0.path("weight").asDouble()).isEqualTo(1.0);

        JsonNode placeR0 = data(mvc.perform(get("/api/places/" + PLACE_P + "/rating")).andExpect(status().isOk()));
        assertThat(placeR0.path("rating").asDouble()).isCloseTo(5.0, within(1e-9));
        assertThat(placeR0.path("nReview").asInt()).isEqualTo(1);

        // Community votes [2, 3] on review1 -> n = 2, C = 2.5, P1 = 3.75, w1 = 1 + log2(3) ≈ 2.5849625007.
        rateAs("rater-1", review1, 2, "ac1-v1").andExpect(status().isOk());
        JsonNode afterTwoVotes = data(rateAs("rater-2", review1, 3, "ac1-v2").andExpect(status().isOk()));
        double w1 = 1.0 + Math.log(3.0) / Math.log(2.0);
        assertThat(afterTwoVotes.path("communityCount").asInt()).isEqualTo(2);
        assertThat(afterTwoVotes.path("communityAverage").asDouble()).isCloseTo(2.5, within(1e-4));
        assertThat(afterTwoVotes.path("reviewScore").asDouble()).isCloseTo(3.75, within(1e-4));
        assertThat(afterTwoVotes.path("weight").asDouble()).isCloseTo(w1, within(1e-9));

        // Author 2 adds REVIEW with A = 2, n = 0 -> P2 = 2.0, w2 = 1.0.
        // R = round((3.75 * w1 + 2.0) / (w1 + 1.0), 4) = 3.2618.
        createReview("author-2", PLACE_P, "PUBLIC", 2, Map.of(), List.of(), "ac1-r2");
        JsonNode placeRTwo = data(mvc.perform(get("/api/places/" + PLACE_P + "/rating")).andExpect(status().isOk()));
        assertThat(placeRTwo.path("rating").asDouble()).isCloseTo(3.2618, within(1e-4));
        assertThat(placeRTwo.path("nReview").asInt()).isEqualTo(2);

        // Same rater (rater-1) changes score 2 -> 5: n stays 2 (never double-counted), C = 4.0, P1 = 4.5, R = 3.8026.
        JsonNode afterUpdate = data(rateAs("rater-1", review1, 5, "ac1-v1-upd").andExpect(status().isOk()));
        assertThat(afterUpdate.path("communityCount").asInt()).isEqualTo(2);
        assertThat(afterUpdate.path("communityAverage").asDouble()).isCloseTo(4.0, within(1e-4));
        assertThat(afterUpdate.path("reviewScore").asDouble()).isCloseTo(4.5, within(1e-4));
        assertThat(afterUpdate.path("myScore").asInt()).isEqualTo(5);
        assertThat(jdbc.queryForObject(
                "select count(*) from community_ratings where review_post_id = ?", Integer.class, review1))
                .isEqualTo(2);
        JsonNode placeRUpd = data(mvc.perform(get("/api/places/" + PLACE_P + "/rating")).andExpect(status().isOk()));
        assertThat(placeRUpd.path("rating").asDouble()).isCloseTo(3.8026, within(1e-4));

        // Proof of NO intermediate rounding: votes [1, 2, 5] -> C = 8/3, P1 = 23/6, w1 = 3.0 -> exact R = 3.375.
        rateAs("rater-1", review1, 1, "ac1-nr-1").andExpect(status().isOk());
        rateAs("rater-2", review1, 2, "ac1-nr-2").andExpect(status().isOk());
        JsonNode repeatVote = data(rateAs("rater-3", review1, 5, "ac1-nr-3").andExpect(status().isOk()));
        assertThat(repeatVote.path("communityCount").asInt()).isEqualTo(3);
        assertThat(repeatVote.path("weight").asDouble()).isCloseTo(3.0, within(1e-9));
        JsonNode exactR = data(mvc.perform(get("/api/places/" + PLACE_P + "/rating")).andExpect(status().isOk()));
        assertThat(exactR.path("rating").asDouble()).isCloseTo(3.375, within(1e-9));
    }

    @Test
    void ac1_onlyLatestReviewPerAuthorCountsAndDeleteFallsBackToPreviousReview() throws Exception {
        clock.set(Instant.parse("2026-09-01T10:00:00Z"));
        String r1 = createReview("author-x", PLACE_P, "PUBLIC", 5, Map.of(), List.of(), "ac1-fb-r1");
        clock.set(Instant.parse("2026-10-06T10:00:00Z"));
        String r2 = createReview("author-x", PLACE_P, "PUBLIC", 2, Map.of(), List.of(), "ac1-fb-r2");
        rateAs("rater-1", r2, 1, "ac1-fb-v1").andExpect(status().isOk());
        rateAs("rater-2", r2, 1, "ac1-fb-v2").andExpect(status().isOk());

        // Before deletion: ONLY R2 (P2 = 0.5*2 + 0.5*1 = 1.5) counts; nReview = 1 (never 2).
        JsonNode before = data(mvc.perform(get("/api/places/" + PLACE_P + "/rating")).andExpect(status().isOk()));
        assertThat(before.path("nReview").asInt()).isEqualTo(1);
        assertThat(before.path("rating").asDouble()).isCloseTo(1.5, within(1e-4));

        // Author deletes R2 via PostService -> immediate fallback to R1 (5.0); R2 votes excluded; ledger retained.
        deleteViaPostService(r2, "author-x", false);

        JsonNode after = data(mvc.perform(get("/api/places/" + PLACE_P + "/rating")).andExpect(status().isOk()));
        assertThat(after.path("nReview").asInt()).isEqualTo(1);
        assertThat(after.path("rating").asDouble()).isCloseTo(5.0, within(1e-4));
        assertThat(jdbc.queryForObject(
                "select count(*) from review_creation_ledger where review_post_id = ?", Integer.class, r2))
                .isEqualTo(1);

        mvc.perform(asUser("author-x", get("/api/posts/" + r2))).andExpect(status().isNotFound());
        mvc.perform(get("/api/reviews/" + r2 + "/rating-summary")).andExpect(status().isNotFound());
        rateAs("rater-3", r2, 5, "ac1-fb-after-del").andExpect(status().isNotFound());
        String placePostsJson = mvc.perform(get("/api/places/" + PLACE_P + "/posts"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(placePostsJson).contains(r1).doesNotContain(r2);
    }

    // -------------------------------------------------------------------------
    // AC2 (AT-12..AT-22): 30-day cooldown, max 2 REVIEW edits, concurrent/retry edit, self-vote
    // -------------------------------------------------------------------------
    @Test
    void ac2_cooldown30DaysMaxTwoEditsConcurrentRetryAndCommunityRatingSelfVote() throws Exception {
        Instant t0 = Instant.parse("2026-09-01T10:00:00Z");
        clock.set(t0);
        String r1 = createReview("author-cd", PLACE_P, "PUBLIC", 4, Map.of("drink-quality", 4), List.of(), "ac2-r1");

        // Cooldown at +29d 23h 59m 59s -> 409 REVIEW_COOLDOWN with retryAt.
        clock.set(t0.plus(Duration.ofDays(30)).minusSeconds(1));
        mvc.perform(asUser("author-cd", post("/api/posts")
                        .header("Idempotency-Key", "ac2-r2-early")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewPayload(PLACE_P, "PUBLIC", 5, Map.of(), List.of()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_COOLDOWN"))
                .andExpect(jsonPath("$.details.retryAt").exists());

        // Self-vote -> 403 SELF_RATING_NOT_ALLOWED; Guest -> 401; Invalid score -> 422; Idempotency replay vs reuse.
        rateAs("author-cd", r1, 5, "ac2-self").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SELF_RATING_NOT_ALLOWED"));
        mvc.perform(put("/api/reviews/" + r1 + "/community-rating")
                        .header("Idempotency-Key", "ac2-guest")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"score\":5}"))
                .andExpect(status().isUnauthorized());
        rateAs("rater-1", r1, 6, "ac2-bad-score").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_REVIEW_SCORE"));
        rateAs("rater-1", r1, 4, "ac2-idem-rate").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myScore").value(4));
        rateAs("rater-1", r1, 4, "ac2-idem-rate").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myScore").value(4));
        rateAs("rater-1", r1, 5, "ac2-idem-rate").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        // Max 2 REVIEW edits + no-op edit + stale expectedVersion + idempotency replay/reuse.
        JsonNode edit1 = data(mvc.perform(asUser("author-cd", patch("/api/reviews/" + r1)
                        .header("Idempotency-Key", "ac2-edit-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Sửa lần 1\",\"authorScore\":5,\"expectedVersion\":1}")))
                .andExpect(status().isOk()));
        assertThat(edit1.path("editCount").asInt()).isEqualTo(1);
        assertThat(edit1.path("remainingEdits").asInt()).isEqualTo(1);
        assertThat(edit1.path("version").asInt()).isEqualTo(2);

        // Replay same Idempotency-Key -> cached 200 without consuming 2nd edit; reuse with diff body -> 409.
        mvc.perform(asUser("author-cd", patch("/api/reviews/" + r1)
                        .header("Idempotency-Key", "ac2-edit-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Sửa lần 1\",\"authorScore\":5,\"expectedVersion\":1}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.editCount").value(1));
        mvc.perform(asUser("author-cd", patch("/api/reviews/" + r1)
                        .header("Idempotency-Key", "ac2-edit-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Khác payload\",\"expectedVersion\":2}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        // No-op edit (identical content & score) -> editCount stays 1.
        mvc.perform(asUser("author-cd", patch("/api/reviews/" + r1)
                        .header("Idempotency-Key", "ac2-noop")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Sửa lần 1\",\"authorScore\":5,\"expectedVersion\":2}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.editCount").value(1));

        // Stale expectedVersion -> 409 CONCURRENT_MODIFICATION.
        mvc.perform(asUser("author-cd", patch("/api/reviews/" + r1)
                        .header("Idempotency-Key", "ac2-stale")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Stale\",\"expectedVersion\":1}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));

        // Real 2-thread concurrent edit race on expectedVersion=2 -> exactly 1 succeeds (editCount=2), 1 conflicts!
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var f1 = pool.submit(() -> runConcurrentEdit("author-cd", r1, "ac2-race-1", "Đua 1", 2, ready, go));
            var f2 = pool.submit(() -> runConcurrentEdit("author-cd", r1, "ac2-race-2", "Đua 2", 2, ready, go));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> outcomes = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select edit_count from review_data where post_id = ?", Integer.class, r1))
                .isEqualTo(2);

        // 3rd edit rejected with 409 REVIEW_EDIT_LIMIT_REACHED.
        mvc.perform(asUser("author-cd", patch("/api/reviews/" + r1)
                        .header("Idempotency-Key", "ac2-edit-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Lần 3\",\"expectedVersion\":3}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_EDIT_LIMIT_REACHED"));

        // Deleting R1 within 30 days does NOT reset cooldown (ledger still blocks), then at +30d exact -> 201 Created.
        deleteViaPostService(r1, "author-cd", false);
        mvc.perform(asUser("author-cd", post("/api/posts")
                        .header("Idempotency-Key", "ac2-after-delete-still-blocked")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewPayload(PLACE_P, "PUBLIC", 5, Map.of(), List.of()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_COOLDOWN"));

        clock.set(t0.plus(Duration.ofDays(30)));
        String r2 = createReview("author-cd", PLACE_P, "PUBLIC", 5, Map.of(), List.of(), "ac2-r2-ok");
        assertThat(r2).isNotBlank();
    }

    // -------------------------------------------------------------------------
    // AC3a (AT-25..AT-29): 12 attributes, >50% threshold, latest/author, fallback, 5+2 cap, Phase 1 filter
    // -------------------------------------------------------------------------
    @Test
    void ac3_twelveAttributesOver50ThresholdNoDoubleCountFallbackAndPhase1Filter() throws Exception {
        // Verify all 12 official SRS §6.1 attributes seeded across the 3 categories.
        assertThat(jdbc.queryForObject("select count(*) from attribute_definitions", Integer.class)).isEqualTo(12);
        assertThat(jdbc.queryForObject("select count(*) from category_attributes where category_id = 'cafe'", Integer.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from category_attributes where category_id = 'restaurant-food'", Integer.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from category_attributes where category_id = 'fashion-store'", Integer.class)).isEqualTo(4);

        // Place P: drink-quality = [5,4,2,3] (50% positive -> hidden); quiet-space = [1,2,2,4] (75% negative -> Disadvantage).
        createReview("u1", PLACE_P, "PUBLIC", 4, Map.of("drink-quality", 5, "quiet-space", 1), List.of(), "ac3-u1");
        createReview("u2", PLACE_P, "PUBLIC", 4, Map.of("drink-quality", 4, "quiet-space", 2), List.of(), "ac3-u2");
        createReview("u3", PLACE_P, "PUBLIC", 3, Map.of("drink-quality", 2, "quiet-space", 2), List.of(), "ac3-u3");
        createReview("u4", PLACE_P, "PUBLIC", 3, Map.of("drink-quality", 3, "quiet-space", 4), List.of(), "ac3-u4");

        for (String query : List.of("", "?expanded=false", "?expanded=true")) {
            JsonNode res = data(mvc.perform(get("/api/places/" + PLACE_P + "/attributes" + query))
                    .andExpect(status().isOk()));
            assertThat(res.path("advantages")).isEmpty();
            assertThat(res.path("disadvantages")).hasSize(1);
            JsonNode quiet = res.path("disadvantages").get(0);
            assertThat(quiet.path("attributeId").asText()).isEqualTo("quiet-space");
            assertThat(quiet.path("respondents").asInt()).isEqualTo(4);
            assertThat(quiet.path("averageScore").asDouble()).isEqualTo(2.25);
            assertThat(quiet.path("negativeRatio").asDouble()).isEqualTo(0.75);
            assertThat(quiet.has("positiveRatio")).isFalse();
        }

        // 5th author adds drink-quality=5 -> 60% positive (>50%) -> Advantage!
        createReview("u5", PLACE_P, "PUBLIC", 5, Map.of("drink-quality", 5), List.of(), "ac3-u5");
        JsonNode after5 = data(mvc.perform(get("/api/places/" + PLACE_P + "/attributes")).andExpect(status().isOk()));
        assertThat(after5.path("advantages")).hasSize(1);
        assertThat(after5.path("advantages").get(0).path("attributeId").asText()).isEqualTo("drink-quality");
        assertThat(after5.path("advantages").get(0).path("respondents").asInt()).isEqualTo(5);
        assertThat(after5.path("advantages").get(0).path("positiveRatio").asDouble()).isEqualTo(0.6);

        // Place Q: Same author X writes R1 (drink=5, service=5), R2 (drink=2), R3 (no attrs).
        // Missing attributes never default to 3; deleting R2 immediately restores drink=5 from R1.
        clock.set(Instant.parse("2026-07-01T10:00:00Z"));
        createReview("author-x", PLACE_Q, "PUBLIC", 5, Map.of("drink-quality", 5, "service-quality", 5), List.of(), "ac3-xr1");
        clock.set(Instant.parse("2026-08-10T10:00:00Z"));
        String xR2 = createReview("author-x", PLACE_Q, "PUBLIC", 2, Map.of("drink-quality", 2), List.of(), "ac3-xr2");
        clock.set(Instant.parse("2026-09-20T10:00:00Z"));
        createReview("author-x", PLACE_Q, "PUBLIC", 4, Map.of(), List.of(), "ac3-xr3");

        JsonNode qBefore = data(mvc.perform(get("/api/places/" + PLACE_Q + "/attributes")).andExpect(status().isOk()));
        assertThat(qBefore.path("advantages")).hasSize(1);
        assertThat(qBefore.path("advantages").get(0).path("attributeId").asText()).isEqualTo("service-quality");
        assertThat(qBefore.path("disadvantages")).hasSize(1);
        assertThat(qBefore.path("disadvantages").get(0).path("attributeId").asText()).isEqualTo("drink-quality");
        assertThat(jdbc.queryForObject(
                "select count(*) from place_attribute_summary where place_id = ?", Integer.class, PLACE_Q))
                .isEqualTo(2);

        deleteViaPostService(xR2, "author-x", false);
        JsonNode qAfter = data(mvc.perform(get("/api/places/" + PLACE_Q + "/attributes")).andExpect(status().isOk()));
        assertThat(qAfter.path("disadvantages")).isEmpty();
        assertThat(qAfter.path("advantages")).hasSize(2);
        assertThat(jdbc.queryForObject(
                "select average_score from place_attribute_summary where place_id = ? and attribute_id = 'drink-quality'",
                Double.class, PLACE_Q)).isCloseTo(5.0, within(1e-4));

        // Place filter (SE214-36 Phase 1 + Phase 2): categoryId, minRating, attributeIds, and amenityIds all live.
        JsonNode filtered = data(mvc.perform(get("/api/places").param("categoryId", "cafe").param("minRating", "3.5"))
                .andExpect(status().isOk())).path("content");
        assertThat(filtered).isNotEmpty();

        JsonNode drinkFiltered = data(mvc.perform(get("/api/places").param("attributeIds", "drink-quality"))
                .andExpect(status().isOk())).path("content");
        List<String> drinkIds = new ArrayList<>();
        drinkFiltered.forEach(item -> drinkIds.add(item.path("id").asText()));
        assertThat(drinkIds).contains(PLACE_P, PLACE_Q);

        JsonNode quietFiltered = data(mvc.perform(get("/api/places").param("attributeIds", "quiet-space"))
                .andExpect(status().isOk())).path("content");
        List<String> quietIds = new ArrayList<>();
        quietFiltered.forEach(item -> quietIds.add(item.path("id").asText()));
        assertThat(quietIds).doesNotContain(PLACE_P);

        JsonNode wifiFiltered = data(mvc.perform(get("/api/places").param("amenityIds", "wifi"))
                .andExpect(status().isOk())).path("content");
        List<String> wifiIds = new ArrayList<>();
        wifiFiltered.forEach(item -> wifiIds.add(item.path("id").asText()));
        assertThat(wifiIds).contains(PLACE_P);

        mvc.perform(get("/api/places").param("attributeIds", "unknown-attr"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    // -------------------------------------------------------------------------
    // AC3b (AT-06..AT-09, AT-30, AT-37): Full privacy matrix + visibility upgrade + PERMANENTLY_CLOSED
    // -------------------------------------------------------------------------
    @Test
    void ac3_privacyMatrixAcrossRolesOfficialFanpageVisibilityUpgradeAndClosedPlace() throws Exception {
        String friendsReview = createReview(AUTHOR, PLACE_P, "FRIENDS", 4,
                Map.of("drink-quality", 5), List.of(REVIEW_MEDIA_ID), "ac3-priv-rev");
        String friendsShare = createShare(AUTHOR, PLACE_P, "FRIENDS", List.of(SHARE_MEDIA_ID), "ac3-priv-shr");
        String publicReview = createReview("author-pub", PLACE_P, "PUBLIC", 5, Map.of(), List.of(), "ac3-pub-rev");
        when(relationships.get("author-pub", BLOCKED)).thenReturn(new PostRelationshipClient.Relationship(true, false));

        // 1. GET /api/places/{P}/posts across Guest, Stranger, Follow-only, Friend, Author, Official Fanpage, Blocked.
        for (MockHttpServletRequestBuilder req : List.of(
                get("/api/places/" + PLACE_P + "/posts"),
                asUser(STRANGER, get("/api/places/" + PLACE_P + "/posts")),
                asUser(FOLLOW_ONLY, get("/api/places/" + PLACE_P + "/posts")))) {
            JsonNode content = data(mvc.perform(req).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", containsString("no-store"))))
                    .path("content");
            // Sees PUBLIC review + ANONYMOUS_READ_ONLY FRIENDS review; FRIENDS SHARE is hidden!
            assertThat(content).hasSize(2);
            assertThat(content).noneMatch(item -> friendsShare.equals(item.path("postId").asText()));
            assertThat(content).anySatisfy(item -> {
                assertThat(item.path("postId").asText()).isEqualTo(friendsReview);
                assertThat(item.path("accessMode").asText()).isEqualTo("ANONYMOUS_READ_ONLY");
                assertThat(item.get("author").isNull()).isTrue();
                assertThat(item.path("authorDisplay").asText()).isEqualTo("Người dùng ẩn danh");
                assertThat(item.has("authorId")).isFalse();
                assertThat(item.has("mediaUrls")).isFalse();
                assertThat(item.path("permissions").path("canViewAuthor").asBoolean()).isFalse();
                assertThat(item.path("permissions").path("canReact").asBoolean()).isFalse();
                assertThat(item.path("permissions").path("canComment").asBoolean()).isFalse();
                assertThat(item.path("permissions").path("canRate").asBoolean()).isFalse();
                assertThat(item.toString()).doesNotContain(AUTHOR).doesNotContain(REVIEW_MEDIA_URL);
            });
        }

        // Official Fanpage of Place P (actingFanpageId=FANPAGE_P): reveals author on FRIENDS REVIEW, hides FRIENDS SHARE, interactions off.
        JsonNode fanpagePlace = data(mvc.perform(asUser(MANAGER_P,
                        get("/api/places/" + PLACE_P + "/posts").param("actingFanpageId", FANPAGE_P)))
                .andExpect(status().isOk())).path("content");
        assertThat(fanpagePlace).hasSize(2);
        assertThat(fanpagePlace).noneMatch(item -> friendsShare.equals(item.path("postId").asText()));
        assertThat(fanpagePlace).anySatisfy(item -> {
            assertThat(item.path("postId").asText()).isEqualTo(friendsReview);
            assertThat(item.path("accessMode").asText()).isEqualTo("FULL");
            assertThat(item.path("author").path("id").asText()).isEqualTo(AUTHOR);
            assertThat(item.path("permissions").path("canViewAuthor").asBoolean()).isTrue();
            assertThat(item.path("permissions").path("canReact").asBoolean()).isFalse();
            assertThat(item.path("permissions").path("canComment").asBoolean()).isFalse();
            assertThat(item.path("permissions").path("canRate").asBoolean()).isFalse();
        });
        // Wrong-place Fanpage -> 403 PERMISSION_DENIED even though MANAGER_Q is personally a friend of AUTHOR!
        mvc.perform(asUser(MANAGER_Q, get("/api/places/" + PLACE_P + "/posts").param("actingFanpageId", FANPAGE_Q)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Friend & Author see all 3 posts (FULL); Blocked sees 0 posts from blocked authors.
        assertThat(data(mvc.perform(asUser(FRIEND, get("/api/places/" + PLACE_P + "/posts")))
                .andExpect(status().isOk())).path("content")).hasSize(3);
        assertThat(data(mvc.perform(asUser(AUTHOR, get("/api/places/" + PLACE_P + "/posts")))
                .andExpect(status().isOk())).path("content")).hasSize(3);
        assertThat(data(mvc.perform(asUser(BLOCKED, get("/api/places/" + PLACE_P + "/posts")))
                .andExpect(status().isOk())).path("content")).isEmpty();

        // 2. Direct post read (GET /api/posts/{id}) & Profile (GET /api/posts/author/{AUTHOR}).
        for (MockHttpServletRequestBuilder req : List.of(
                get("/api/posts/" + friendsReview),
                asUser(STRANGER, get("/api/posts/" + friendsReview)),
                asUser(FOLLOW_ONLY, get("/api/posts/" + friendsReview)),
                asUser(BLOCKED, get("/api/posts/" + friendsReview)),
                get("/api/posts/" + friendsShare),
                asUser(STRANGER, get("/api/posts/" + friendsShare)),
                asUser(BLOCKED, get("/api/posts/" + friendsShare)))) {
            mvc.perform(req).andExpect(status().isNotFound());
        }
        mvc.perform(asUser(FRIEND, get("/api/posts/" + friendsReview)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.author.id").value(AUTHOR))
                .andExpect(jsonPath("$.data.mediaUrls[0]").value(REVIEW_MEDIA_URL))
                .andExpect(jsonPath("$.data.permissions.canRate").value(true));
        mvc.perform(asUser(AUTHOR, get("/api/posts/" + friendsReview)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissions.canRate").value(false));

        for (MockHttpServletRequestBuilder req : List.of(
                get("/api/posts/author/" + AUTHOR),
                asUser(STRANGER, get("/api/posts/author/" + AUTHOR)),
                asUser(FOLLOW_ONLY, get("/api/posts/author/" + AUTHOR)),
                asUser(BLOCKED, get("/api/posts/author/" + AUTHOR)))) {
            assertThat(data(mvc.perform(req).andExpect(status().isOk())).path("content")).isEmpty();
        }
        assertThat(data(mvc.perform(asUser(FRIEND, get("/api/posts/author/" + AUTHOR)))
                .andExpect(status().isOk())).path("content")).hasSize(2);

        // 3. Internal batch hydration, media access, comment-access, and comment-read-access seams.
        String ids = friendsReview + "," + friendsShare;
        for (String denied : List.of("", STRANGER, FOLLOW_ONLY, BLOCKED)) {
            assertThat(data(mvc.perform(get("/internal/posts/batch").param("ids", ids).param("viewerId", denied))
                    .andExpect(status().isOk()))).isEmpty();
            mvc.perform(get("/internal/posts/media-access")
                            .param("mediaUrl", REVIEW_MEDIA_URL).param("ownerId", AUTHOR).param("viewerId", denied))
                    .andExpect(status().isOk()).andExpect(jsonPath("$").value(false));
            mvc.perform(get("/internal/posts/" + friendsReview + "/comment-access").param("viewerId", denied))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.exists").value(false))
                    .andExpect(jsonPath("$.accessible").value(false));
            mvc.perform(get("/internal/posts/" + friendsReview + "/comment-read-access").param("viewerId", denied))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessible").value(false));
        }
        for (String allowed : List.of(FRIEND, AUTHOR)) {
            assertThat(data(mvc.perform(get("/internal/posts/batch").param("ids", ids).param("viewerId", allowed))
                    .andExpect(status().isOk()))).hasSize(2);
            mvc.perform(get("/internal/posts/media-access")
                            .param("mediaUrl", REVIEW_MEDIA_URL).param("ownerId", AUTHOR).param("viewerId", allowed))
                    .andExpect(status().isOk()).andExpect(jsonPath("$").value(true));
            mvc.perform(get("/internal/posts/" + friendsReview + "/comment-access").param("viewerId", allowed))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.exists").value(true))
                    .andExpect(jsonPath("$.accessible").value(true))
                    .andExpect(jsonPath("$.ownerId").value(AUTHOR));
            mvc.perform(get("/internal/posts/" + friendsReview + "/comment-read-access").param("viewerId", allowed))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.accessible").value(true));
        }

        // The feed's public source offers other people's PUBLIC reviews only, and none from a closed place.
        assertThat(recentPublicReviews(STRANGER)).containsExactly(publicReview);
        assertThat(recentPublicReviews(FRIEND)).containsExactly(publicReview);
        assertThat(recentPublicReviews("author-pub")).isEmpty();
        jdbc.update("update places set business_status='PERMANENTLY_CLOSED' where id=?", PLACE_P);
        assertThat(recentPublicReviews(STRANGER)).isEmpty();
        jdbc.update("update places set business_status='ACTIVE' where id=?", PLACE_P);

        // 4. Community Rating privacy across Stranger/Follow-only/Blocked/Friend.
        rateAs(STRANGER, friendsReview, 5, "ac3-rate-str").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_RATEABLE"));
        rateAs(FOLLOW_ONLY, friendsReview, 5, "ac3-rate-fol").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_RATEABLE"));
        rateAs(BLOCKED, friendsReview, 1, "ac3-rate-blk-fri").andExpect(status().isNotFound());
        rateAs(BLOCKED, publicReview, 1, "ac3-rate-blk-pub").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
        rateAs(FRIEND, friendsReview, 5, "ac3-rate-fri").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myScore").value(5));

        // 5. Visibility upgrade (FRIENDS -> PUBLIC allowed without consuming edits; PUBLIC -> FRIENDS rejected 409).
        mvc.perform(asUser(AUTHOR, patch("/api/posts/" + friendsReview + "/visibility")
                        .header("Idempotency-Key", "ac3-vis-up")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visibility\":\"PUBLIC\",\"expectedVersion\":1}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.visibility").value("PUBLIC"))
                .andExpect(jsonPath("$.data.editCount").value(0))
                .andExpect(jsonPath("$.data.version").value(2));
        mvc.perform(asUser(AUTHOR, patch("/api/posts/" + friendsReview + "/visibility")
                        .header("Idempotency-Key", "ac3-vis-down")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visibility\":\"FRIENDS\",\"expectedVersion\":2}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIBILITY_DOWNGRADE_NOT_ALLOWED"));

        // 6. Place PERMANENTLY_CLOSED: history stays readable, interactions blocked.
        mvc.perform(asAdmin(patch("/api/places/" + PLACE_P)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessStatus\":\"PERMANENTLY_CLOSED\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.businessStatus").value("PERMANENTLY_CLOSED"));
        mvc.perform(get("/internal/posts/" + friendsReview + "/comment-access").param("viewerId", FRIEND))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.accessible").value(false))
                .andExpect(jsonPath("$.denialCode").value("PLACE_CLOSED"));
        mvc.perform(get("/internal/posts/" + friendsReview + "/comment-read-access").param("viewerId", FRIEND))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessible").value(true));
        rateAs(FRIEND, friendsReview, 2, "ac3-rate-closed").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REVIEW_NOT_RATEABLE"));
        mvc.perform(asUser(AUTHOR, patch("/api/reviews/" + friendsReview)
                        .header("Idempotency-Key", "ac3-edit-closed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Sửa khi đã đóng\",\"expectedVersion\":2}")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------
    private int runConcurrentEdit(String actorId, String reviewId, String key, String content,
                                  long expectedVersion, CountDownLatch ready, CountDownLatch go) throws Exception {
        ready.countDown();
        go.await(5, TimeUnit.SECONDS);
        try {
            CurrentUserContext.setForTests(actorId, List.of("USER"));
            JsonNode body = mapper.readTree("{\"content\":\"" + content + "\",\"expectedVersion\":" + expectedVersion + "}");
            placePosts.updateReview(reviewId, body, key);
            return 200;
        } catch (PostPayloadFailure failure) {
            return failure.status();
        } finally {
            CurrentUserContext.clearForTests();
        }
    }

    private void deleteViaPostService(String postId, String actorId, boolean moderation) {
        var singleDs = new SingleConnectionDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password, true);
        try {
            var cfg = new Configuration().addAnnotatedClass(Post.class)
                    .setPhysicalNamingStrategy(new CamelCaseToUnderscoresNamingStrategy())
                    .setProperty("hibernate.default_schema", schema)
                    .setProperty("hibernate.hbm2ddl.auto", "validate");
            cfg.getProperties().put(org.hibernate.cfg.AvailableSettings.DATASOURCE, singleDs);
            try (SessionFactory factory = cfg.buildSessionFactory()) {
                var jpaTxManager = new JpaTransactionManager(factory);
                jpaTxManager.setDataSource(singleDs);
                jpaTxManager.afterPropertiesSet();
                var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(factory);
                var repository = new JpaRepositoryFactory(sharedEm).getRepository(PostRepository.class);
                var sharedPostRepo = transactional(new PlaceLinkedPostRepository(new JdbcTemplate(singleDs), schema), jpaTxManager);
                var rawPostService = new PostService(repository, kafka, userService, fanpageAuth);
                ReflectionTestUtils.setField(rawPostService, "typedRelationships", relationships);
                ReflectionTestUtils.setField(rawPostService, "placeLinkedPosts", sharedPostRepo);
                var postService = transactional(rawPostService, jpaTxManager);
                if (moderation) {
                    postService.removeForModeration(postId);
                } else {
                    CurrentUserContext.setForTests(actorId, List.of("USER"));
                    try {
                        postService.deletePost(postId);
                    } finally {
                        CurrentUserContext.clearForTests();
                    }
                }
            }
        } finally {
            singleDs.destroy();
        }
    }

    private String reviewPayload(String placeId, String visibility, int authorScore,
                                 Map<String, Integer> attributes, List<String> mediaIds) throws Exception {
        var review = new LinkedHashMap<String, Object>();
        review.put("authorScore", authorScore);
        if (!attributes.isEmpty()) {
            var list = new ArrayList<Map<String, Object>>();
            attributes.forEach((attrId, score) -> list.add(Map.of("attributeId", attrId, "score", score)));
            review.put("attributes", list);
        }
        var payload = new LinkedHashMap<String, Object>();
        payload.put("postType", "REVIEW");
        payload.put("visibility", visibility);
        payload.put("placeId", placeId);
        payload.put("content", "Đánh giá nghiệm thu SE214-40");
        if (!mediaIds.isEmpty()) {
            payload.put("mediaIds", mediaIds);
        }
        payload.put("review", review);
        return mapper.writeValueAsString(payload);
    }

    private List<String> recentPublicReviews(String viewer) throws Exception {
        String body = mvc.perform(get("/internal/posts/recent-public-reviews").param("viewerId", viewer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return List.of(mapper.readValue(body, String[].class));
    }

    private String createReview(String author, String placeId, String visibility, int authorScore,
                                Map<String, Integer> attributes, List<String> mediaIds, String key) throws Exception {
        return data(mvc.perform(asUser(author, post("/api/posts")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewPayload(placeId, visibility, authorScore, attributes, mediaIds))))
                .andExpect(status().isCreated())).path("postId").asText();
    }

    private String createShare(String author, String placeId, String visibility, List<String> mediaIds, String key) throws Exception {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("postType", "SHARE");
        payload.put("visibility", visibility);
        payload.put("placeId", placeId);
        payload.put("content", "Chia sẻ nghiệm thu SE214-40");
        if (!mediaIds.isEmpty()) {
            payload.put("mediaIds", mediaIds);
        }
        return data(mvc.perform(asUser(author, post("/api/posts")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(payload))))
                .andExpect(status().isCreated())).path("postId").asText();
    }

    private ResultActions rateAs(String raterId, String reviewId, int score, String key) throws Exception {
        return mvc.perform(asUser(raterId, put("/api/reviews/" + reviewId + "/community-rating")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"score\":" + score + "}")));
    }

    private static MockHttpServletRequestBuilder asUser(String userId, MockHttpServletRequestBuilder builder) {
        return builder.header("X-User-Id", userId).header("X-User-Roles", "USER");
    }

    private static MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder builder) {
        return builder.header("X-User-Id", ADMIN).header("X-User-Roles", "ADMIN");
    }

    private JsonNode data(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T target, PlatformTransactionManager txManager) {
        var factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    private static final class ClearSessionFilter extends OncePerRequestFilter {
        private final Session session;

        private ClearSessionFilter(Session session) {
            this.session = session;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            session.clear();
            chain.doFilter(request, response);
        }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
