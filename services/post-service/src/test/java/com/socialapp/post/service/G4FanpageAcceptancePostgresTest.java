package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.controller.FanpageReviewReplyController;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.controller.PostAudienceController;
import com.socialapp.post.controller.PostController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.controller.ReviewController;
import com.socialapp.post.controller.ReviewRatingController;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.FanpageReviewReplyRepository;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-47 (Issue #87) Gate G4 PostgreSQL acceptance tests for post-service (AT-09, AT-33, AT-34, AT-48):
 * - AC1: Multi-actor Fanpage reply, FRIENDS REVIEW author-identity isolation (Official Place A vs Pending vs
 *        Official Place B vs Regular user vs Guest/Stranger), zero personal-identity leak, closure guard.
 * - AC1/AT-33: OWNER/ADMIN/EDITOR and regular users cannot edit, change visibility, or delete customer REVIEW
 *        or mutate canonical Place fields; personal vs Fanpage identity separation is strictly enforced.
 */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class G4FanpageAcceptancePostgresTest {

    private static final String PLACE_A = "place-a-g4";
    private static final String PLACE_B = "place-b-g4";
    private static final String PAGE_A_OFFICIAL = "page-a-official";
    private static final String PAGE_PENDING = "page-a-pending";
    private static final String PAGE_B_OFFICIAL = "page-b-official";

    private static final String CUSTOMER = "customer-g4";
    private static final String CUSTOMER_PUBLIC = "customer-public-g4";
    private static final String OWNER_A = "owner-a-g4";
    private static final String ADMIN_A = "admin-a-g4";
    private static final String EDITOR_A = "editor-a-g4";
    private static final String OWNER_PENDING = "owner-pending-g4";
    private static final String OWNER_B = "owner-b-g4";
    private static final String REGULAR_USER = "regular-user-g4";
    private static final String PRIVATE_MEDIA_URL = "/api/media/g4-priv-m1/content/private-cup.jpg";

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PostMediaClient media = mock(PostMediaClient.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final FanpageAuthorizationClient fanpages = mock(FanpageAuthorizationClient.class);

    private JdbcTemplate adminJdbc;
    private JdbcTemplate jdbc;
    private String schema;
    private SessionFactory sessionFactory;
    private Session session;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "se214_g4_post_" + UUID.randomUUID().toString().replace("-", "");
        adminJdbc.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();

        var ds = new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(ds);
        var txManager = new DataSourceTransactionManager(ds);
        var txAdvice = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());
        var txTemplate = new TransactionTemplate(txManager);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-27T07:00:00Z"), ZoneOffset.UTC);

        var postRepo = new PlaceLinkedPostRepository(jdbc, schema);
        var verifier = new PlaceFanpageVerifier(fanpages);
        var access = new PlaceLinkedPostAccess(relationships, verifier);
        var placePostsRaw = new PlaceLinkedPostService(postRepo, media, accounts, relationships, mapper, fixedClock, txTemplate);
        placePostsRaw.setAccess(access);
        var placePosts = proxy(placePostsRaw, txAdvice);
        var idempotency = new PostIdempotencyRepository(jdbc, schema);
        var audienceService = proxy(new PostAudienceService(
                new PostAudienceRepository(jdbc, schema), idempotency, placePosts, access, accounts, mapper, fixedClock), txAdvice);
        var reviewRating = proxy(new ReviewRatingService(
                postRepo, new ReviewRatingRepository(jdbc, schema), new PlaceScoreRepository(jdbc, schema),
                idempotency, accounts, access, mapper, fixedClock), txAdvice);
        var replyService = proxy(new FanpageReviewReplyService(
                new FanpageReviewReplyRepository(jdbc, schema), fanpages, accounts, relationships, mapper, fixedClock), txAdvice);
        var placeQuery = proxy(new PlaceQueryService(new PlaceReadRepository(jdbc, schema)), txAdvice);

        sessionFactory = new Configuration()
                .addAnnotatedClass(Post.class)
                .setPhysicalNamingStrategy(new CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", url)
                .setProperty("hibernate.connection.username", user)
                .setProperty("hibernate.connection.password", password)
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory();
        session = sessionFactory.openSession();
        var jpaPostRepo = new JpaRepositoryFactory(session).getRepository(PostRepository.class);
        var postService = new PostService(jpaPostRepo, null, mock(UserServiceClient.class), fanpages);

        mvc = MockMvcBuilders.standaloneSetup(
                        new PostController(postService, mapper, placePosts),
                        new PostAudienceController(audienceService),
                        new PlaceController(placeQuery, mapper),
                        new ReviewController(placePosts),
                        new ReviewRatingController(reviewRating),
                        new FanpageReviewReplyController(replyService))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler())
                .addFilters(new HeaderAuthFilter(), new ClearSessionFilter(session))
                .build();

        jdbc.update("insert into places(id,name,primary_category_id,address,latitude,longitude) values "
                + "(?,'Cafe Chi Nhánh A','cafe','123 Nguyễn Huệ, Q1',10.774,106.703),"
                + "(?,'Cafe Chi Nhánh B','cafe','456 Lê Lợi, Q1',10.772,106.699)", PLACE_A, PLACE_B);

        when(accounts.get(anyString())).thenAnswer(inv ->
                ApiResponse.success(new PostAccountClient.Account(inv.getArgument(0), "ACTIVE")));
        when(media.get("g4-priv-m1")).thenReturn(ApiResponse.success(
                new PostMediaClient.Media("g4-priv-m1", CUSTOMER, PRIVATE_MEDIA_URL, "image/jpeg")));

        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, false));
        // OWNER_B is personally friends with CUSTOMER, yet acting as PAGE_B_OFFICIAL at PLACE_A must still be denied!
        when(relationships.get(CUSTOMER, OWNER_B)).thenReturn(new PostRelationshipClient.Relationship(false, true));
        when(relationships.get(OWNER_B, CUSTOMER)).thenReturn(new PostRelationshipClient.Relationship(false, true));

        Map<String, String> officialPlaceByPage = Map.of(
                PAGE_A_OFFICIAL, PLACE_A,
                PAGE_B_OFFICIAL, PLACE_B
        );
        Map<String, Set<String>> managersByPage = Map.of(
                PAGE_A_OFFICIAL, Set.of(OWNER_A, ADMIN_A, EDITOR_A),
                PAGE_PENDING, Set.of(OWNER_PENDING),
                PAGE_B_OFFICIAL, Set.of(OWNER_B)
        );
        when(fanpages.isOfficialFanpage(anyString(), anyString())).thenAnswer(inv ->
                inv.getArgument(1).equals(officialPlaceByPage.get(inv.getArgument(0))));
        when(fanpages.canManagePosts(anyString(), anyString())).thenAnswer(inv ->
                managersByPage.getOrDefault(inv.getArgument(0), Set.of()).contains(inv.getArgument(1)));
        when(fanpages.getPlaceAccess(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String pageId = inv.getArgument(0);
            String placeId = inv.getArgument(1);
            String actorId = inv.getArgument(2);
            boolean official = placeId.equals(officialPlaceByPage.get(pageId));
            boolean manager = managersByPage.getOrDefault(pageId, Set.of()).contains(actorId);
            return new FanpageAuthorizationClient.FanpagePlaceAccess(
                    official, manager, official ? "Official " + pageId : null);
        });
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
        if (session != null && session.isOpen()) session.close();
        if (sessionFactory != null) sessionFactory.close();
        if (adminJdbc != null && schema != null) adminJdbc.execute("drop schema " + schema + " cascade");
    }

    @Test
    void ac1_onlyOfficialFanpageOfPlaceASeesFriendsReviewFullAndCanReplyWhileOutsidersStayAnonymous() throws Exception {
        String reviewId = createFriendsReviewAtPlaceA();
        createFriendsShareAtPlaceA();

        // 1. Official Fanpage A managers (OWNER, ADMIN, EDITOR) see FULL REVIEW FRIENDS + canFanpageReply=true,
        //    and NEVER see customer's FRIENDS SHARE.
        for (String manager : List.of(OWNER_A, ADMIN_A, EDITOR_A)) {
            mvc.perform(get("/api/places/" + PLACE_A + "/posts")
                            .header("X-User-Id", manager).header("X-User-Roles", "USER")
                            .header("X-Fanpage-Id", PAGE_A_OFFICIAL))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.content.length()").value(1))
                    .andExpect(jsonPath("$.data.content[0].postId").value(reviewId))
                    .andExpect(jsonPath("$.data.content[0].accessMode").value("FULL"))
                    .andExpect(jsonPath("$.data.content[0].author.id").value(CUSTOMER))
                    .andExpect(jsonPath("$.data.content[0].permissions.canFanpageReply").value(true))
                    .andExpect(jsonPath("$.data.content[0].permissions.canRate").value(false));
        }

        // 2. Pending Fanpage, Official Fanpage of Place B (even with personal friendship!), and Regular user
        //    cannot read Place A in unauthorized Fanpage context -> 403.
        mvc.perform(get("/api/places/" + PLACE_A + "/posts")
                        .header("X-User-Id", OWNER_PENDING).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_PENDING))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/places/" + PLACE_A + "/posts")
                        .header("X-User-Id", OWNER_B).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_B_OFFICIAL))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/places/" + PLACE_A + "/posts")
                        .header("X-User-Id", REGULAR_USER).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_A_OFFICIAL))
                .andExpect(status().isForbidden());

        // 3. Unauthorized actors attempting POST /api/reviews/{id}/fanpage-reply -> 403 / 400 and 0 rows stored.
        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("X-User-Id", OWNER_PENDING).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_PENDING)
                        .header("Idempotency-Key", "g4-rep-pending")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"" + PAGE_PENDING + "\",\"content\":\"Reply từ trang chưa duyệt\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("X-User-Id", OWNER_B).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_B_OFFICIAL)
                        .header("Idempotency-Key", "g4-rep-wrong-branch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"" + PAGE_B_OFFICIAL + "\",\"content\":\"Reply từ chi nhánh B\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("X-User-Id", REGULAR_USER).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_A_OFFICIAL)
                        .header("Idempotency-Key", "g4-rep-regular")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"" + PAGE_A_OFFICIAL + "\",\"content\":\"User thường giả mạo\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("X-User-Id", OWNER_A).header("X-User-Roles", "USER")
                        .header("Idempotency-Key", "g4-rep-no-fp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Thiếu fanpageId\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        assertThat(jdbc.queryForObject("select count(*) from fanpage_review_replies", Integer.class)).isZero();

        // 4. Official Fanpage A replies via POST /api/reviews/{id}/fanpage-reply (idempotent on same key,
        //    hides manager personal identity).
        String replyPayload = "{\"fanpageId\":\"" + PAGE_A_OFFICIAL + "\",\"content\":\"Cảm ơn bạn đã ghé Chi Nhánh A!\"}";
        String createdJson = mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("X-User-Id", OWNER_A).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_A_OFFICIAL)
                        .header("Idempotency-Key", "g4-rep-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(replyPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fanpageId").value(PAGE_A_OFFICIAL))
                .andExpect(jsonPath("$.data.official").value(true))
                .andExpect(jsonPath("$.data.content").value("Cảm ơn bạn đã ghé Chi Nhánh A!"))
                .andReturn().getResponse().getContentAsString();
        assertThat(createdJson).doesNotContain(OWNER_A);
        String replyId = mapper.readTree(createdJson).path("data").path("id").asText();

        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("X-User-Id", OWNER_A).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_A_OFFICIAL)
                        .header("Idempotency-Key", "g4-rep-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(replyPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(replyId));
        assertThat(jdbc.queryForObject("select count(*) from fanpage_review_replies where review_post_id = ?",
                Integer.class, reviewId)).isEqualTo(1);

        // 5. Public GET /api/reviews/{id}/fanpage-replies and Guest/Stranger Place read expose official reply
        //    with ZERO leak of customer identity, manager identity, or private media URL (AT-09, AT-34).
        String listRepliesRaw = mvc.perform(get("/api/reviews/" + reviewId + "/fanpage-replies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(replyId))
                .andReturn().getResponse().getContentAsString();
        assertThat(listRepliesRaw).doesNotContain(OWNER_A).doesNotContain(CUSTOMER);

        String anonPlaceRaw = mvc.perform(get("/api/places/" + PLACE_A + "/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].accessMode").value("ANONYMOUS_READ_ONLY"))
                .andExpect(jsonPath("$.data.content[0].author").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].fanpageReplies[0].id").value(replyId))
                .andReturn().getResponse().getContentAsString();
        assertThat(anonPlaceRaw)
                .doesNotContain(CUSTOMER)
                .doesNotContain(OWNER_A)
                .doesNotContain(PRIVATE_MEDIA_URL);

        // 6. AT-48: Once Place A is PERMANENTLY_CLOSED, new Fanpage replies are rejected with 409 PLACE_CLOSED.
        jdbc.update("update places set business_status = 'PERMANENTLY_CLOSED' where id = ?", PLACE_A);
        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("X-User-Id", ADMIN_A).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_A_OFFICIAL)
                        .header("Idempotency-Key", "g4-rep-closed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"" + PAGE_A_OFFICIAL + "\",\"content\":\"Phản hồi sau khi đóng cửa\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
    }

    @Test
    void ac1_at33_ownerManagerAndRegularUserCannotModifyCustomerReviewOrCanonicalPlace() throws Exception {
        String reviewId = createFriendsReviewAtPlaceA();
        String customerPublicReviewId = createPublicReviewAtPlaceA();

        // OWNER, ADMIN, EDITOR, and REGULAR_USER are all refused on edit, visibility change, delete, and canonical PATCH
        for (String actor : List.of(OWNER_A, ADMIN_A, EDITOR_A, REGULAR_USER)) {
            // Anti-enumeration on unreadable FRIENDS review returns uniform 404 (#230); on readable PUBLIC review returns 403 PERMISSION_DENIED
            mvc.perform(patch("/api/reviews/" + reviewId)
                            .header("X-User-Id", actor).header("X-User-Roles", "USER")
                            .header("Idempotency-Key", "g4-edit-friends-" + actor)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedVersion\":1,\"content\":\"Sửa trái phép\",\"authorScore\":5}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

            mvc.perform(patch("/api/reviews/" + customerPublicReviewId)
                            .header("X-User-Id", actor).header("X-User-Roles", "USER")
                            .header("Idempotency-Key", "g4-edit-" + actor)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedVersion\":1,\"content\":\"Sửa trái phép\",\"authorScore\":5}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

            // Anti-enumeration on FRIENDS review returns 404; on PUBLIC review returns 403 PERMISSION_DENIED
            mvc.perform(patch("/api/posts/" + reviewId + "/visibility")
                            .header("X-User-Id", actor).header("X-User-Roles", "USER")
                            .header("Idempotency-Key", "g4-vis-friends-" + actor)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedVersion\":1,\"visibility\":\"PUBLIC\"}"))
                    .andExpect(status().isNotFound());

            mvc.perform(patch("/api/posts/" + customerPublicReviewId + "/visibility")
                            .header("X-User-Id", actor).header("X-User-Roles", "USER")
                            .header("Idempotency-Key", "g4-vis-pub-" + actor)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedVersion\":1,\"visibility\":\"FRIENDS\"}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

            mvc.perform(delete("/api/posts/" + reviewId)
                            .header("X-User-Id", actor).header("X-User-Roles", "USER"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

            mvc.perform(patch("/api/places/" + PLACE_A)
                            .header("X-User-Id", actor).header("X-User-Roles", "USER")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Đổi tên trái phép\"}"))
                    .andExpect(status().isForbidden());
        }

        // Fanpage identity cannot publish a REVIEW or cast a CommunityRating vote (BR-06, AT-33)
        String publicReviewAtB = """
                {"postType":"REVIEW","visibility":"PUBLIC","placeId":"%s",
                 "content":"Đánh giá từ tài khoản","review":{"authorScore":5}}
                """.formatted(PLACE_B);

        mvc.perform(post("/api/posts")
                        .header("X-User-Id", OWNER_A).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_A_OFFICIAL)
                        .header("Idempotency-Key", "g4-fp-review-forbidden")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(publicReviewAtB))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FANPAGE_REVIEW_FORBIDDEN"));

        mvc.perform(put("/api/reviews/" + customerPublicReviewId + "/community-rating")
                        .header("X-User-Id", OWNER_A).header("X-User-Roles", "USER")
                        .header("X-Fanpage-Id", PAGE_A_OFFICIAL)
                        .header("Idempotency-Key", "g4-fp-vote-forbidden")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Personal account of OWNER_A (without X-Fanpage-Id) CAN write personal REVIEW and vote community rating
        mvc.perform(post("/api/posts")
                        .header("X-User-Id", OWNER_A).header("X-User-Roles", "USER")
                        .header("Idempotency-Key", "g4-personal-review-ok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(publicReviewAtB))
                .andExpect(status().isCreated());
        mvc.perform(put("/api/reviews/" + customerPublicReviewId + "/community-rating")
                        .header("X-User-Id", OWNER_A).header("X-User-Roles", "USER")
                        .header("Idempotency-Key", "g4-personal-vote-ok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myScore").value(4));

        // Directly verify PostgreSQL state: customer's FRIENDS REVIEW and Place A canonical row are 100% intact
        Map<String, Object> reviewRow = jdbc.queryForMap(
                "select p.author_id, p.content, p.privacy, p.publish_status, p.version, r.author_score, r.edit_count "
                        + "from posts p join review_data r on r.post_id = p.id where p.id = ?", reviewId);
        assertThat(reviewRow)
                .containsEntry("author_id", CUSTOMER)
                .containsEntry("content", "Không gian yên tĩnh, cà phê rất ngon")
                .containsEntry("privacy", "FRIENDS")
                .containsEntry("publish_status", "PUBLISHED");
        assertThat(((Number) reviewRow.get("version")).longValue()).isEqualTo(1L);
        assertThat(((Number) reviewRow.get("author_score")).intValue()).isEqualTo(4);
        assertThat(((Number) reviewRow.get("edit_count")).intValue()).isZero();

        Map<String, Object> placeRow = jdbc.queryForMap("select name, address from places where id = ?", PLACE_A);
        assertThat(placeRow)
                .containsEntry("name", "Cafe Chi Nhánh A")
                .containsEntry("address", "123 Nguyễn Huệ, Q1");
    }

    private String createFriendsReviewAtPlaceA() throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/api/posts")
                        .header("X-User-Id", CUSTOMER).header("X-User-Roles", "USER")
                        .header("Idempotency-Key", "g4-create-friends-rev-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "postType": "REVIEW",
                                  "visibility": "FRIENDS",
                                  "placeId": "%s",
                                  "content": "Không gian yên tĩnh, cà phê rất ngon",
                                  "mediaIds": ["g4-priv-m1"],
                                  "review": {
                                    "authorScore": 4,
                                    "attributes": [
                                      {"attributeId": "drink-quality", "score": 5},
                                      {"attributeId": "quiet-space", "score": 4}
                                    ]
                                  }
                                }
                                """.formatted(PLACE_A)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.publishStatus").value("PUBLISHED"))
                .andReturn().getResponse().getContentAsString());
        return created.path("data").path("postId").asText();
    }

    private String createPublicReviewAtPlaceA() throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/api/posts")
                        .header("X-User-Id", CUSTOMER_PUBLIC).header("X-User-Roles", "USER")
                        .header("Idempotency-Key", "g4-create-public-rev-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "postType": "REVIEW",
                                  "visibility": "PUBLIC",
                                  "placeId": "%s",
                                  "content": "Quán mở sáng sớm, đồ uống ổn định",
                                  "review": {"authorScore": 4}
                                }
                                """.formatted(PLACE_A)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        return created.path("data").path("postId").asText();
    }

    private void createFriendsShareAtPlaceA() throws Exception {
        mvc.perform(post("/api/posts")
                        .header("X-User-Id", CUSTOMER).header("X-User-Roles", "USER")
                        .header("Idempotency-Key", "g4-create-share-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "postType": "SHARE",
                                  "visibility": "FRIENDS",
                                  "placeId": "%s",
                                  "content": "Check-in riêng tư cùng bạn bè"
                                }
                                """.formatted(PLACE_A)))
                .andExpect(status().isCreated());
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, TransactionInterceptor advice) {
        var pf = new ProxyFactory(target);
        pf.addAdvice(advice);
        return (T) pf.getProxy();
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
}
