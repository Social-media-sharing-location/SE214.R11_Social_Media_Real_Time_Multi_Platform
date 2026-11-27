package com.socialapp.post.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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
 * SE214-42 PostgreSQL integration tests for post-service covering AT-09, AT-33, AT-34, AT-48, and canonical Place guard.
 */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class FanpageReviewReplyAndGovernancePostgresTest {

    private static final String PRIVATE_MEDIA_URL = "/api/media/priv-m1/content/secret-photo.jpg";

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
        schema = "se214_42_post_" + UUID.randomUUID().toString().replace("-", "");
        adminJdbc.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();

        var ds = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(ds);
        var txManager = new DataSourceTransactionManager(ds);
        var txAdvice = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());
        var txTemplate = new TransactionTemplate(txManager);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-27T02:00:00Z"), ZoneOffset.UTC);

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
                .build();

        jdbc.update("insert into places(id,name,primary_category_id,address,latitude,longitude) values "
                + "('place-x','Cafe Chi nhánh X','cafe','10 Lý Thường Kiệt, Q10',10.77,106.66),"
                + "('place-y','Cafe Chi nhánh Y','cafe','20 Nguyễn Huệ, Q1',10.78,106.70)");

        when(accounts.get(anyString())).thenAnswer(inv ->
                ApiResponse.success(new PostAccountClient.Account(inv.getArgument(0), "ACTIVE")));
        when(media.get("priv-m1")).thenReturn(ApiResponse.success(
                new PostMediaClient.Media("priv-m1", "author-u", PRIVATE_MEDIA_URL, "image/jpeg")));
        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, false));
        when(relationships.get("author-u", "friend-u")).thenReturn(new PostRelationshipClient.Relationship(false, true));
        when(relationships.get("author-u", "blocked-u")).thenReturn(new PostRelationshipClient.Relationship(true, false));

        when(fanpages.isOfficialFanpage("fanpage-a", "place-x")).thenReturn(true);
        when(fanpages.canManagePosts("fanpage-a", "mgr-a")).thenReturn(true);
        when(fanpages.isOfficialFanpage("fanpage-b", "place-y")).thenReturn(true);
        when(fanpages.canManagePosts("fanpage-b", "mgr-b")).thenReturn(true);

        when(fanpages.getPlaceAccess("fanpage-a", "place-x", "mgr-a"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(true, true, "Cafe Chi nhánh X Official"));
        when(fanpages.getPlaceAccess("fanpage-a", "place-y", "mgr-a"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(false, true, null));
        when(fanpages.getPlaceAccess("fanpage-b", "place-x", "mgr-b"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(false, true, null));
        when(fanpages.getPlaceAccess("fanpage-c", "place-x", "mgr-c"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(false, true, null));
        when(fanpages.getPlaceAccess("fanpage-a", "place-x", "outsider-u"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(true, false, "Cafe Chi nhánh X Official"));
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
        if (session != null && session.isOpen()) session.close();
        if (sessionFactory != null) sessionFactory.close();
        if (adminJdbc != null && schema != null) adminJdbc.execute("drop schema " + schema + " cascade");
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, TransactionInterceptor advice) {
        var pf = new ProxyFactory(target);
        pf.addAdvice(advice);
        return (T) pf.getProxy();
    }

    private String createReview(String author, String placeId, String visibility, int score, String mediaId, String key) throws Exception {
        CurrentUserContext.setForTests(author, List.of("USER"));
        String mediaPart = mediaId == null ? "" : ",\"mediaIds\":[\"" + mediaId + "\"]";
        String res = mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"postType":"REVIEW","visibility":"%s","placeId":"%s",
                                 "content":"Đồ uống ngon tại %s","review":{"authorScore":%d}%s}
                                """.formatted(visibility, placeId, placeId, score, mediaPart)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(res).path("data").path("postId").asText();
    }

    @Test
    void officialFanpageReplyEndToEndOnPostgresAndOutsiderAnonymousSafety() throws Exception {
        String reviewId = createReview("author-u", "place-x", "FRIENDS", 4, "priv-m1", "rev-1");

        // Wrong branch Fanpage B denied on both read context and reply write
        CurrentUserContext.setForTests("mgr-b", List.of("USER"));
        mvc.perform(get("/api/places/place-x/posts").header("X-Fanpage-Id", "fanpage-b"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("Idempotency-Key", "rep-wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"fanpage-b\",\"content\":\"Sai chi nhánh\"}"))
                .andExpect(status().isForbidden());

        // Official Fanpage A sees FULL + canFanpageReply=true, and replies idempotently
        CurrentUserContext.setForTests("mgr-a", List.of("USER"));
        mvc.perform(get("/api/places/place-x/posts").header("X-Fanpage-Id", "fanpage-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].accessMode").value("FULL"))
                .andExpect(jsonPath("$.data.content[0].permissions.canFanpageReply").value(true));

        String payload = "{\"fanpageId\":\"fanpage-a\",\"content\":\"Cảm ơn bạn đã góp ý cho chi nhánh X!\"}";
        String createdBody = mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("Idempotency-Key", "rep-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fanpageId").value("fanpage-a"))
                .andExpect(jsonPath("$.data.official").value(true))
                .andReturn().getResponse().getContentAsString();
        String replyId = mapper.readTree(createdBody).path("data").path("id").asText();

        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("Idempotency-Key", "rep-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(replyId));
        assertThat(jdbc.queryForObject("select count(*) from fanpage_review_replies", Integer.class)).isEqualTo(1);

        // Friend sees FULL + reply; Guest sees ANONYMOUS_READ_ONLY + reply with zero private metadata
        CurrentUserContext.setForTests("friend-u", List.of("USER"));
        mvc.perform(get("/api/places/place-x/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].accessMode").value("FULL"))
                .andExpect(jsonPath("$.data.content[0].fanpageReplies[0].id").value(replyId));

        CurrentUserContext.clearForTests();
        String anonRaw = mvc.perform(get("/api/places/place-x/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].accessMode").value("ANONYMOUS_READ_ONLY"))
                .andExpect(jsonPath("$.data.content[0].author").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].fanpageReplies[0].id").value(replyId))
                .andReturn().getResponse().getContentAsString();
        assertThat(anonRaw)
                .doesNotContain("author-u")
                .doesNotContain("mgr-a")
                .doesNotContain(PRIVATE_MEDIA_URL);

        // Closure policy: PERMANENTLY_CLOSED rejects new replies with 409 PLACE_CLOSED
        jdbc.update("update places set business_status = 'PERMANENTLY_CLOSED' where id = 'place-x'");
        CurrentUserContext.setForTests("mgr-a", List.of("USER"));
        mvc.perform(post("/api/reviews/" + reviewId + "/fanpage-reply")
                        .header("Idempotency-Key", "rep-closed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"fanpage-a\",\"content\":\"Sau khi đóng cửa\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
    }

    @Test
    void managerPersonalAccountCanReviewAndVoteWhileFanpageIdentityAndReviewMutationsAreBlocked() throws Exception {
        String userReviewId = createReview("author-u", "place-x", "PUBLIC", 4, null, "rev-user-1");

        CurrentUserContext.setForTests("mgr-a", List.of("USER"));

        // Manager cannot edit/delete user REVIEW or PATCH canonical Place
        mvc.perform(patch("/api/reviews/" + userReviewId)
                        .header("Idempotency-Key", "mgr-patch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"content\":\"Sửa\",\"authorScore\":5}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        mvc.perform(delete("/api/posts/" + userReviewId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        mvc.perform(patch("/api/places/place-x")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Đổi tên trái phép\"}"))
                .andExpect(status().isForbidden());

        // Under Fanpage identity: creating REVIEW or voting CommunityRating -> 403
        String reviewBody = """
                {"postType":"REVIEW","visibility":"PUBLIC","placeId":"place-y",
                 "content":"Review cá nhân","review":{"authorScore":5}}
                """;
        mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "fp-rev")
                        .header("X-Fanpage-Id", "fanpage-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FANPAGE_REVIEW_FORBIDDEN"));

        mvc.perform(put("/api/reviews/" + userReviewId + "/community-rating")
                        .header("Idempotency-Key", "fp-vote")
                        .header("X-Fanpage-Id", "fanpage-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Under personal account: Manager M CAN create REVIEW and vote on another user's REVIEW
        mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "personal-rev")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewBody))
                .andExpect(status().isCreated());

        mvc.perform(put("/api/reviews/" + userReviewId + "/community-rating")
                        .header("Idempotency-Key", "personal-vote")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myScore").value(5));
    }
}
