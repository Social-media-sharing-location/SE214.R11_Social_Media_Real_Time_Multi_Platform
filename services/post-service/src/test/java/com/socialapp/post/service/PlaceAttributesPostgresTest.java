package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.controller.PostController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.controller.ReviewController;
import com.socialapp.post.entity.Post;
import com.socialapp.post.proposal.ProposalMediaClient;
import com.socialapp.post.proposal.ProposalRequest;
import com.socialapp.post.proposal.ProposalService;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.PostRepository;
import com.socialapp.post.repository.ProposalDecisionRepository;
import org.flywaydb.core.Flyway;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real-PostgreSQL integration tests for SE214-33 (#78):
 * - AC1: 12 official SRS §6.1 attributes seeded across 3 categories; author-only edit within the 2-edit REVIEW limit.
 * - AC2 (AT-25/AT-26): one effective answer per (author, Place, attribute) from the latest PUBLISHED REVIEW that
 *   answered that attribute; editing an older REVIEW does not override a newer one; missing answers never default to 3.
 * - AC3 (AT-27..AT-29): 1–2 negative, 3 neutral, 4–5 positive; >50% classification, 5+2 default cap, expanded=true,
 *   and recalculation/fallback on REVIEW deletion, moderation removal, and Proposal approval.
 */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PlaceAttributesPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final ProposalMediaClient proposalMedia = mock(ProposalMediaClient.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-01T10:00:00Z"));

    private String url;
    private String user;
    private String password;
    private JdbcTemplate adminJdbc;
    private JdbcTemplate jdbc;
    private String schema;
    private DataSourceTransactionManager txManager;
    private PlaceLinkedPostRepository postRepo;
    private ProposalDecisionService proposalDecisions;
    private ProposalPostProcessor proposalProcessor;
    private ProposalService proposals;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        url = System.getenv("POST_TEST_POSTGRES_URL");
        user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "se214_33_" + UUID.randomUUID().toString().replace("-", "");
        adminJdbc.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();

        var rawDataSource = new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(rawDataSource);
        txManager = new DataSourceTransactionManager(rawDataSource);
        var txTemplate = new TransactionTemplate(txManager);
        var txInterceptor = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());

        postRepo = new PlaceLinkedPostRepository(jdbc, schema);
        var placePosts = proxy(new PlaceLinkedPostService(postRepo, mock(PostMediaClient.class),
                accounts, relationships, mapper, clock, txTemplate), txInterceptor);
        var placeQuery = proxy(new PlaceQueryService(new PlaceReadRepository(jdbc, schema)), txInterceptor);
        proposals = new ProposalService(jdbc, proposalMedia, mapper, txManager);
        var decisionRepo = new ProposalDecisionRepository(jdbc, schema);
        proposalDecisions = new ProposalDecisionService(decisionRepo,
                postRepo, accounts, mapper, txManager, clock);
        proposalProcessor = new ProposalPostProcessor(decisionRepo, postRepo, mapper, txManager, clock);

        mvc = MockMvcBuilders.standaloneSetup(
                        new PostController(mock(PostService.class), mapper, placePosts),
                        new ReviewController(placePosts),
                        new PlaceController(placeQuery, mapper))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter(mapper))
                .build();

        when(accounts.get(anyString())).thenAnswer(call ->
                ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE", List.of("USER", "ADMIN"))));
        when(relationships.get(anyString(), anyString()))
                .thenReturn(new PostRelationshipClient.Relationship(false, true));
        doReturn(ApiResponse.success(new ProposalMediaClient.Media("img-1", "alice", "image/jpeg")))
                .when(proposalMedia).get("img-1");

        jdbc.update("insert into places(id,name,primary_category_id,address,latitude,longitude) values "
                + "('cafe-1','Quán Cà Phê 1','cafe','1 Lê Lợi',10.77,106.66),"
                + "('multi-1','Tổ Hợp 3 Lĩnh Vực','cafe','3 Lê Lợi',10.77,106.66)");
        jdbc.update("insert into place_secondary_categories(place_id,category_id) values "
                + "('multi-1','restaurant-food'), ('multi-1','fashion-store')");
    }

    @AfterEach
    void cleanup() {
        CurrentUserContext.clearForTests();
        if (adminJdbc != null && schema != null) {
            adminJdbc.execute("drop schema " + schema + " cascade");
        }
    }

    @Test
    void ac1SeedsTwelveOfficialAttributesValidatesCategoriesAndEnforcesAuthorTwoEditLimit() throws Exception {
        Map<String, String> defs = new LinkedHashMap<>();
        jdbc.query("select id, name from attribute_definitions order by id", rs -> {
            defs.put(rs.getString(1), rs.getString(2));
        });
        assertThat(defs).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("drink-quality", "Chất lượng đồ uống"),
                Map.entry("quiet-space", "Không gian yên tĩnh"),
                Map.entry("study-work-friendly", "Phù hợp học tập/làm việc"),
                Map.entry("service-quality", "Chất lượng phục vụ"),
                Map.entry("food-quality", "Chất lượng món ăn"),
                Map.entry("hygiene", "Vệ sinh"),
                Map.entry("comfortable-space", "Không gian thoải mái"),
                Map.entry("staff-attitude", "Thái độ nhân viên"),
                Map.entry("style-variety", "Đa dạng mẫu mã"),
                Map.entry("value-for-money", "Tương xứng giá – chất lượng"),
                Map.entry("fitting-room", "Trải nghiệm phòng thử"),
                Map.entry("fashion-staff-attitude", "Thái độ nhân viên")
        ));
        assertThat(jdbc.queryForObject("select count(*) from category_attributes", Integer.class)).isEqualTo(12);

        // Fashion attribute rejected on cafe-only Place, but accepted on multi-category Place
        actor("alice");
        mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "bad-cat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"postType":"REVIEW","visibility":"PUBLIC","placeId":"cafe-1","content":"Sai danh mục",
                                 "review":{"authorScore":4,"attributes":[{"attributeId":"style-variety","score":5}]}}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_ATTRIBUTE"));

        String reviewId = createReview("alice", "cafe-1", 4, Map.of("drink-quality", 4), "ac1-create");

        // Non-author cannot edit attributes
        actor("bob");
        patchReview(reviewId, "ac1-foreign",
                "{\"expectedVersion\":1,\"attributes\":[{\"attributeId\":\"drink-quality\",\"score\":1}]}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Edit 1: content only -> edit_count = 1
        actor("alice");
        patchReview(reviewId, "ac1-e1", "{\"expectedVersion\":1,\"content\":\"Cập nhật nhận xét\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.editCount").value(1))
                .andExpect(jsonPath("$.data.remainingEdits").value(1));

        // Edit 2: atomic PATCH changing BOTH authorScore and attributes -> edit_count = 2
        patchReview(reviewId, "ac1-e2",
                "{\"expectedVersion\":2,\"authorScore\":2,\"attributes\":[{\"attributeId\":\"drink-quality\",\"score\":5},{\"attributeId\":\"quiet-space\",\"score\":1}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.editCount").value(2))
                .andExpect(jsonPath("$.data.remainingEdits").value(0))
                .andExpect(jsonPath("$.data.version").value(3));

        // Edit 3: blocked by 2-edit limit
        patchReview(reviewId, "ac1-e3",
                "{\"expectedVersion\":3,\"attributes\":[]}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW_EDIT_LIMIT_REACHED"));

        actor(null);
        JsonNode attrs = data(mvc.perform(get("/api/places/cafe-1/attributes")).andExpect(status().isOk()));
        assertThat(attrs.path("advantages")).hasSize(1);
        assertThat(attrs.path("advantages").get(0).path("attributeId").asText()).isEqualTo("drink-quality");
        assertThat(attrs.path("advantages").get(0).path("averageScore").asDouble()).isEqualTo(5.0);
        assertThat(attrs.path("advantages").get(0).path("positiveRatio").asDouble()).isEqualTo(1.0);
        assertThat(attrs.path("advantages").get(0).has("negativeRatio")).isFalse();

        assertThat(attrs.path("disadvantages")).hasSize(1);
        assertThat(attrs.path("disadvantages").get(0).path("attributeId").asText()).isEqualTo("quiet-space");
        assertThat(attrs.path("disadvantages").get(0).path("averageScore").asDouble()).isEqualTo(1.0);
        assertThat(attrs.path("disadvantages").get(0).path("negativeRatio").asDouble()).isEqualTo(1.0);
        assertThat(attrs.path("disadvantages").get(0).has("positiveRatio")).isFalse();
    }

    @Test
    void ac2AndAc3PerAuthorEffectiveAnswerOldEditImmunityAndFallbackOnRemoval() throws Exception {
        clock.set(Instant.parse("2026-10-01T10:00:00Z"));
        String rOld = createReview("author-x", "cafe-1", 5,
                Map.of("drink-quality", 2, "quiet-space", 5), "r-old");

        // 35 days later, author-x writes R_new answering ONLY drink-quality=5 (omitting quiet-space)
        clock.set(Instant.parse("2026-11-05T10:00:00Z"));
        String rNew = createReview("author-x", "cafe-1", 4,
                Map.of("drink-quality", 5), "r-new");

        // Another author publishes a REVIEW with NO attributes and one with neutral score=3 on service-quality
        createReview("author-omitted", "cafe-1", 5, Map.of(), "r-omit");
        createReview("author-neutral", "cafe-1", 3, Map.of("service-quality", 3), "r-neutral");

        actor(null);
        JsonNode initial = data(mvc.perform(get("/api/places/cafe-1/attributes")).andExpect(status().isOk()));
        assertThat(initial.path("advantages")).hasSize(2);
        assertThat(findAttr(initial.path("advantages"), "drink-quality").path("averageScore").asDouble()).isEqualTo(5.0);
        assertThat(findAttr(initial.path("advantages"), "drink-quality").path("respondents").asInt()).isEqualTo(1);
        assertThat(findAttr(initial.path("advantages"), "quiet-space").path("averageScore").asDouble()).isEqualTo(5.0);
        assertThat(findAttr(initial.path("advantages"), "quiet-space").path("respondents").asInt()).isEqualTo(1);
        assertThat(initial.path("disadvantages")).isEmpty();

        // Persisted summary row for drink-quality reflects respondents=1, score=5 (missing answers never defaulted to 3)
        var summaryRow = jdbc.queryForMap(
                "select respondents, average_score, positive_count, negative_count from place_attribute_summary where place_id='cafe-1' and attribute_id='drink-quality'");
        assertThat(summaryRow.get("respondents")).isEqualTo(1);
        assertThat((BigDecimal) summaryRow.get("average_score")).isEqualByComparingTo("5");

        // AT-26: Editing R_old afterwards (drink-quality: 2 -> 1, clearing quiet-space) does NOT usurp R_new on drink-quality
        clock.set(Instant.parse("2026-11-06T10:00:00Z"));
        actor("author-x");
        patchReview(rOld, "edit-r-old",
                "{\"expectedVersion\":1,\"attributes\":[{\"attributeId\":\"drink-quality\",\"score\":1}]}")
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("select published_at from posts where id=?", java.sql.Timestamp.class, rOld).toInstant())
                .isEqualTo(Instant.parse("2026-10-01T10:00:00Z"));

        actor(null);
        JsonNode afterOldEdit = data(mvc.perform(get("/api/places/cafe-1/attributes")).andExpect(status().isOk()));
        assertThat(afterOldEdit.path("advantages")).hasSize(1);
        assertThat(afterOldEdit.path("advantages").get(0).path("attributeId").asText()).isEqualTo("drink-quality");
        assertThat(afterOldEdit.path("advantages").get(0).path("averageScore").asDouble()).isEqualTo(5.0);
        assertThat(afterOldEdit.path("disadvantages")).isEmpty();

        // Removing R_new via PostService.deletePost falls back to R_old (drink-quality = 1 -> disadvantage)
        deleteViaPostService(rNew, "author-x", false);
        var fallbackSummary = jdbc.queryForMap(
                "select respondents, average_score, positive_count, negative_count from place_attribute_summary where place_id='cafe-1' and attribute_id='drink-quality'");
        assertThat(fallbackSummary.get("respondents")).isEqualTo(1);
        assertThat((BigDecimal) fallbackSummary.get("average_score")).isEqualByComparingTo("1");
        assertThat(fallbackSummary.get("positive_count")).isEqualTo(0);
        assertThat(fallbackSummary.get("negative_count")).isEqualTo(1);

        JsonNode afterDeleteNew = data(mvc.perform(get("/api/places/cafe-1/attributes")).andExpect(status().isOk()));
        assertThat(afterDeleteNew.path("advantages")).isEmpty();
        assertThat(afterDeleteNew.path("disadvantages")).hasSize(1);
        assertThat(afterDeleteNew.path("disadvantages").get(0).path("attributeId").asText()).isEqualTo("drink-quality");
        assertThat(afterDeleteNew.path("disadvantages").get(0).path("averageScore").asDouble()).isEqualTo(1.0);
        assertThat(afterDeleteNew.path("disadvantages").get(0).path("respondents").asInt()).isEqualTo(1);
        assertThat(afterDeleteNew.path("disadvantages").get(0).path("negativeRatio").asDouble()).isEqualTo(1.0);

        // Moderation removal of R_old clears remaining summary
        deleteViaPostService(rOld, null, true);
        JsonNode afterModeration = data(mvc.perform(get("/api/places/cafe-1/attributes")).andExpect(status().isOk()));
        assertThat(afterModeration.path("advantages")).isEmpty();
        assertThat(afterModeration.path("disadvantages")).isEmpty();
        assertThat(jdbc.queryForObject(
                "select count(*) from place_attribute_summary where place_id='cafe-1' and attribute_id='drink-quality'",
                Integer.class)).isZero();
    }

    @Test
    void ac3ThresholdVectorsMultiCategoryTruncationProposalPublishAndPlaceClosure() throws Exception {
        // AT-27: [5, 4, 2, 3] -> 50% positive -> hidden; +[5] -> 60% positive -> advantage
        int[] scores = {5, 4, 2, 3};
        for (int i = 0; i < scores.length; i++) {
            createReview("u-" + i, "cafe-1", 4, Map.of("drink-quality", scores[i]), "at27-" + i);
        }
        actor(null);
        JsonNode at50 = data(mvc.perform(get("/api/places/cafe-1/attributes")).andExpect(status().isOk()));
        assertThat(at50.path("advantages")).isEmpty();
        assertThat(at50.path("disadvantages")).isEmpty();

        createReview("u-4", "cafe-1", 5, Map.of("drink-quality", 5), "at27-4");
        JsonNode at60 = data(mvc.perform(get("/api/places/cafe-1/attributes")).andExpect(status().isOk()));
        assertThat(at60.path("advantages")).hasSize(1);
        assertThat(at60.path("advantages").get(0).path("averageScore").asDouble()).isEqualTo(3.8);
        assertThat(at60.path("advantages").get(0).path("respondents").asInt()).isEqualTo(5);
        assertThat(at60.path("advantages").get(0).path("positiveRatio").asDouble()).isEqualTo(0.6);

        // AT-28 & AT-29: Multi-category Place with all 12 attributes (7 Pros, 3 Cons, 2 exact-50% unclassified)
        createReview("m-1", "multi-1", 5, Map.ofEntries(
                Map.entry("drink-quality", 5),
                Map.entry("quiet-space", 5),
                Map.entry("study-work-friendly", 5),
                Map.entry("service-quality", 4),
                Map.entry("food-quality", 5),
                Map.entry("hygiene", 4),
                Map.entry("comfortable-space", 4),
                Map.entry("staff-attitude", 1),
                Map.entry("style-variety", 2),
                Map.entry("value-for-money", 2),
                Map.entry("fitting-room", 5),
                Map.entry("fashion-staff-attitude", 4)
        ), "m-1");
        createReview("m-2", "multi-1", 4, Map.ofEntries(
                Map.entry("drink-quality", 5),
                Map.entry("quiet-space", 5),
                Map.entry("study-work-friendly", 4),
                Map.entry("service-quality", 4),
                Map.entry("food-quality", 5),
                Map.entry("staff-attitude", 1),
                Map.entry("style-variety", 2),
                Map.entry("fitting-room", 2),
                Map.entry("fashion-staff-attitude", 2)
        ), "m-2");
        createReview("m-3", "multi-1", 5, Map.of(
                "drink-quality", 5,
                "staff-attitude", 1
        ), "m-3");

        actor(null);
        JsonNode collapsed = data(mvc.perform(get("/api/places/multi-1/attributes")).andExpect(status().isOk()));
        assertThat(collapsed.path("advantages")).hasSize(5);
        assertThat(collapsed.path("disadvantages")).hasSize(2);
        assertThat(collapsed.path("hasMore").asBoolean()).isTrue();
        assertThat(collapsed.path("advantages").get(0).path("attributeId").asText()).isEqualTo("drink-quality");
        assertThat(collapsed.path("disadvantages").get(0).path("attributeId").asText()).isEqualTo("staff-attitude");

        JsonNode expanded = data(mvc.perform(get("/api/places/multi-1/attributes").param("expanded", "true"))
                .andExpect(status().isOk()));
        assertThat(expanded.path("advantages")).hasSize(7);
        assertThat(expanded.path("disadvantages")).hasSize(3);
        assertThat(expanded.path("hasMore").asBoolean()).isFalse();
        Set<String> returnedIds = new java.util.HashSet<>();
        expanded.path("advantages").forEach(n -> returnedIds.add(n.path("attributeId").asText()));
        expanded.path("disadvantages").forEach(n -> returnedIds.add(n.path("attributeId").asText()));
        assertThat(returnedIds).doesNotContain("fitting-room", "fashion-staff-attitude");

        // Permanently closed Place remains readable (200), ARCHIVED Place returns 404
        jdbc.update("update places set business_status='PERMANENTLY_CLOSED' where id='multi-1'");
        mvc.perform(get("/api/places/multi-1/attributes")).andExpect(status().isOk());
        jdbc.update("update places set record_status='ARCHIVED' where id='multi-1'");
        mvc.perform(get("/api/places/multi-1/attributes")).andExpect(status().isNotFound());

        // Proposal with secondary category + pending REVIEW publishes attributes once approved & drained
        CurrentUserContext.setForTests("alice", List.of("USER"));
        var proposal = proposals.create(
                new ProposalRequest("Tiệm Mới", "cafe", List.of("fashion-store"), List.of("img-1"), "9 Nguyễn Huệ", 10.77, 106.70),
                "prop-create");
        mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "prop-rev")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"postType":"REVIEW","visibility":"PUBLIC","placeProposalId":"%s","content":"Chờ duyệt",
                                 "review":{"authorScore":5,"attributes":[{"attributeId":"style-variety","score":5}]}}
                                """.formatted(proposal.id())))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/places/" + proposal.id() + "/attributes")).andExpect(status().isNotFound());

        CurrentUserContext.setForTests("admin", List.of("ADMIN"));
        JsonNode approved = proposalDecisions.decide(proposal.id(), mapper.readTree("{\"decision\":\"APPROVE\"}"), "prop-approve");
        proposalProcessor.drain();
        String newPlaceId = approved.path("placeId").asText();

        actor(null);
        JsonNode publishedAttrs = data(mvc.perform(get("/api/places/" + newPlaceId + "/attributes")).andExpect(status().isOk()));
        assertThat(publishedAttrs.path("advantages")).hasSize(1);
        assertThat(publishedAttrs.path("advantages").get(0).path("attributeId").asText()).isEqualTo("style-variety");
    }

    private void deleteViaPostService(String postId, String actorId, boolean moderation) {
        var singleDs = new org.springframework.jdbc.datasource.SingleConnectionDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password, true);
        try {
            var cfg = new Configuration().addAnnotatedClass(Post.class)
                    .setPhysicalNamingStrategy(new CamelCaseToUnderscoresNamingStrategy())
                    .setProperty("hibernate.default_schema", schema)
                    .setProperty("hibernate.hbm2ddl.auto", "validate");
            cfg.getProperties().put(org.hibernate.cfg.AvailableSettings.DATASOURCE, singleDs);
            try (SessionFactory factory = cfg.buildSessionFactory()) {
                var jpaTxManager = new org.springframework.orm.jpa.JpaTransactionManager(factory);
                jpaTxManager.setDataSource(singleDs);
                jpaTxManager.afterPropertiesSet();
                var jpaTxInterceptor = new TransactionInterceptor(jpaTxManager, new AnnotationTransactionAttributeSource());
                var sharedEm = org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(factory);
                var repository = new JpaRepositoryFactory(sharedEm).getRepository(PostRepository.class);
                var sharedPostRepo = proxy(new PlaceLinkedPostRepository(new JdbcTemplate(singleDs), schema), jpaTxInterceptor);
                var rawPostService = new PostService(repository, null, null, null);
                ReflectionTestUtils.setField(rawPostService, "placeLinkedPosts", sharedPostRepo);
                var postService = proxy(rawPostService, jpaTxInterceptor);
                if (moderation) {
                    postService.removeForModeration(postId);
                } else {
                    actor(actorId);
                    postService.deletePost(postId);
                }
            }
        } finally {
            singleDs.destroy();
        }
    }

    private String createReview(String author, String placeId, int authorScore,
                                Map<String, Integer> attributes, String key) throws Exception {
        actor(author);
        var root = mapper.createObjectNode()
                .put("postType", "REVIEW")
                .put("visibility", "PUBLIC")
                .put("placeId", placeId)
                .put("content", "Đánh giá " + key);
        var review = root.putObject("review").put("authorScore", authorScore);
        if (!attributes.isEmpty()) {
            var arr = review.putArray("attributes");
            attributes.forEach((attrId, score) -> arr.addObject().put("attributeId", attrId).put("score", score));
        }
        JsonNode created = data(mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(root.toString()))
                .andExpect(status().isCreated()));
        return created.path("postId").asText();
    }

    private ResultActions patchReview(String reviewId, String key, String jsonBody) throws Exception {
        return mvc.perform(patch("/api/reviews/" + reviewId)
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonBody));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private static JsonNode findAttr(JsonNode array, String attributeId) {
        for (JsonNode item : array) {
            if (attributeId.equals(item.path("attributeId").asText())) return item;
        }
        throw new AssertionError("Attribute not found: " + attributeId);
    }

    private static void actor(String userId) {
        if (userId == null) {
            CurrentUserContext.clearForTests();
        } else {
            CurrentUserContext.setForTests(userId, List.of("USER"));
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target, TransactionInterceptor tx) {
        ProxyFactory pf = new ProxyFactory(target);
        pf.setProxyTargetClass(true);
        pf.addAdvice(tx);
        return (T) pf.getProxy();
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant initial) {
            this.instant = initial;
        }

        void set(Instant next) {
            this.instant = next;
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
            return instant;
        }
    }
}
