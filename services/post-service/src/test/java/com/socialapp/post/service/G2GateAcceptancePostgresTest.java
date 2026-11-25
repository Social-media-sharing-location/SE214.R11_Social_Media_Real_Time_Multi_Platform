package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.controller.PostAudienceController;
import com.socialapp.post.controller.PostController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.controller.ProposalDecisionController;
import com.socialapp.post.proposal.ProposalController;
import com.socialapp.post.proposal.ProposalExceptionHandler;
import com.socialapp.post.proposal.ProposalMediaClient;
import com.socialapp.post.proposal.ProposalService;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.PostAudienceRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import com.socialapp.post.repository.ProposalDecisionRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-29 (#36) — End-to-end Gate G2 acceptance tests across real PostgreSQL (Flyway V1–V6,
 * PostgreSQL 18.7 on CI ubuntu-latest) and the HTTP controller chain:
 * ProposalController -> PostController -> ProposalDecisionController
 * -> ProposalPostProcessor -> PostOutboxPublisher -> PlaceController & PostAudienceController.
 *
 * Covers SRS v1.4 AT-01..AT-04, AT-22, AT-41, AT-42, AT-44, and the server side of AT-45.
 */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class G2GateAcceptancePostgresTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Instant now = Instant.parse("2026-11-25T10:00:00Z");

    private final ProposalMediaClient proposalMedia = mock(ProposalMediaClient.class);
    private final PostMediaClient postMedia = mock(PostMediaClient.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);

    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String schema;
    private TransactionTemplate tx;
    private ProposalPostProcessor processor;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "g2_gate_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();

        var dataSource = new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
        var transactions = new DataSourceTransactionManager(dataSource);
        tx = new TransactionTemplate(transactions);
        var clock = Clock.fixed(now, ZoneOffset.UTC);

        var proposalService = transactionalProxy(
                new ProposalService(jdbc, proposalMedia, mapper, transactions), transactions);
        var postRepo = new PlaceLinkedPostRepository(jdbc, schema);
        var placeLinkedPosts = transactionalProxy(
                new PlaceLinkedPostService(postRepo, postMedia, accounts, relationships, mapper, clock, tx), transactions);
        var decisionRepo = new ProposalDecisionRepository(jdbc, schema);
        var decisionService = new ProposalDecisionService(decisionRepo, postRepo, accounts, mapper, transactions, clock);
        processor = new ProposalPostProcessor(decisionRepo, postRepo, mapper, transactions, clock);
        var placeQueryService = transactionalProxy(
                new PlaceQueryService(new PlaceReadRepository(jdbc, schema)), transactions);
        var audienceService = transactionalProxy(
                new PostAudienceService(new PostAudienceRepository(jdbc, schema),
                        new PostIdempotencyRepository(jdbc, schema),
                        placeLinkedPosts,
                        new PlaceLinkedPostAccess(relationships),
                        accounts, mapper, clock),
                transactions);

        mvc = MockMvcBuilders.standaloneSetup(
                        new ProposalController(proposalService),
                        new PostController(mock(PostService.class), mapper, placeLinkedPosts),
                        new ProposalDecisionController(decisionService),
                        new PlaceController(placeQueryService, mapper),
                        new PostAudienceController(audienceService))
                .defaultResponseCharacterEncoding(StandardCharsets.UTF_8)
                .setControllerAdvice(
                        new ProposalExceptionHandler(),
                        new PostPayloadExceptionHandler(),
                        new GlobalExceptionHandler())
                .build();

        when(proposalMedia.get("img-prop-1"))
                .thenReturn(ApiResponse.success(new ProposalMediaClient.Media("img-prop-1", "proposer-1", "image/png")));
        when(postMedia.get("img-post-1"))
                .thenReturn(ApiResponse.success(new PostMediaClient.Media("img-post-1", "proposer-1", "/api/media/img-post-1/content/p.jpg", "image/jpeg")));
        when(accounts.get("proposer-1"))
                .thenReturn(ApiResponse.success(new PostAccountClient.Account("proposer-1", "ACTIVE", List.of("USER"))));
        when(accounts.get("admin-1"))
                .thenReturn(ApiResponse.success(new PostAccountClient.Account("admin-1", "ACTIVE", List.of("ADMIN"))));
        when(relationships.get(anyString(), anyString()))
                .thenReturn(new PostRelationshipClient.Relationship(false, false));
    }

    @AfterEach
    void cleanup() {
        CurrentUserContext.clearForTests();
        if (schema != null) admin.execute("drop schema " + schema + " cascade");
    }

    @SuppressWarnings("unchecked")
    private <T> T transactionalProxy(T target, DataSourceTransactionManager transactions) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private String postState(String postId) {
        return jdbc.queryForObject("select publish_status from posts where id = ?", String.class, postId);
    }

    private String createProposal(String idempotencyKey, String payloadJson) throws Exception {
        CurrentUserContext.setForTests("proposer-1", List.of("USER"));
        String body = mvc.perform(post("/api/place-proposals")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType("application/json")
                        .content(payloadJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body).path("data").path("id").asText();
    }

    private String createPendingPost(String idempotencyKey, String payloadJson) throws Exception {
        CurrentUserContext.setForTests("proposer-1", List.of("USER"));
        String body = mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType("application/json")
                        .content(payloadJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.publishStatus").value("PENDING_PLACE"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body).path("data").path("postId").asText();
    }

    /** Kịch bản 1 (AT-01, AT-41, AT-44): thiếu ảnh & tọa độ sai bị từ chối; đề xuất hợp lệ có ghim lưu đúng tọa độ cuối. */
    @Test
    void scenario1_missingImageAndInvalidCoordinatesRejectedAndMovedPinSaved() throws Exception {
        CurrentUserContext.setForTests("proposer-1", List.of("USER"));

        // AT-01: missing imageIds and empty imageIds are both rejected (422 INVALID_PROPOSAL)
        for (String missingImages : List.of(
                "{\"name\":\"Quan Thieu Anh\",\"primaryCategoryId\":\"cafe\",\"address\":\"227 Nguyen Van Cu\"}",
                "{\"name\":\"Quan Thieu Anh\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[],\"address\":\"227 Nguyen Van Cu\"}")) {
            mvc.perform(post("/api/place-proposals")
                            .header("Idempotency-Key", "g2-s1-no-img-" + UUID.randomUUID())
                            .contentType("application/json")
                            .content(missingImages))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("INVALID_PROPOSAL"));
        }

        // AT-44: out-of-range, swapped (lat=106.659, lng=10.7735), half-coordinate, and raw NaN rejected
        for (String invalidCoords : List.of(
                "{\"name\":\"Bad Lat\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],\"address\":\"A\",\"latitude\":91,\"longitude\":106.66}",
                "{\"name\":\"Bad Lng\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],\"address\":\"A\",\"latitude\":10.77,\"longitude\":181}",
                "{\"name\":\"Swapped\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],\"address\":\"A\",\"latitude\":106.659,\"longitude\":10.7735}",
                "{\"name\":\"Half\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],\"address\":\"A\",\"latitude\":10.77}")) {
            mvc.perform(post("/api/place-proposals")
                            .header("Idempotency-Key", "g2-s1-bad-coord-" + UUID.randomUUID())
                            .contentType("application/json")
                            .content(invalidCoords))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("INVALID_LOCATION"));
        }
        mvc.perform(post("/api/place-proposals")
                        .header("Idempotency-Key", "g2-s1-nan")
                        .contentType("application/json")
                        .content("{\"name\":\"NaN\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],\"address\":\"A\",\"latitude\":NaN,\"longitude\":106.66}"))
                .andExpect(status().isBadRequest());

        assertThat(count("place_proposals")).isZero();

        // AT-01 + AT-41: valid proposal with moved final pin coordinates (10.7735, 106.659)
        String proposalId = createProposal("g2-s1-valid",
                "{\"name\":\"Cà phê Góc Sân\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],"
                        + "\"address\":\"227 Nguyễn Văn Cừ, Q.5, TP.HCM\",\"latitude\":10.7735,\"longitude\":106.659}");

        mvc.perform(get("/api/place-proposals/" + proposalId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.latitude").value(10.7735))
                .andExpect(jsonPath("$.data.longitude").value(106.659));
        assertThat(count("place_proposals")).isEqualTo(1);
    }

    /** Kịch bản 2 (AT-02, AT-03, AT-42): bài chờ ẩn đến khi duyệt; duyệt lặp tạo đúng 1 Place và xuất bản mỗi bài đúng 1 lần. */
    @Test
    @SuppressWarnings("unchecked")
    void scenario2_pendingPostsStayHiddenAndRepeatApprovePublishesOnceToPlace() throws Exception {
        String proposalId = createProposal("g2-s2-prop",
                "{\"name\":\"Cà phê Góc Sân\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],"
                        + "\"address\":\"227 Nguyễn Văn Cừ, Q.5, TP.HCM\",\"latitude\":10.7735,\"longitude\":106.659}");

        String shareId = createPendingPost("g2-s2-share",
                "{\"postType\":\"SHARE\",\"visibility\":\"PUBLIC\",\"placeProposalId\":\"" + proposalId
                        + "\",\"content\":\"Quán mới mở rất đẹp\",\"mediaIds\":[\"img-post-1\"]}");
        String reviewId = createPendingPost("g2-s2-review",
                "{\"postType\":\"REVIEW\",\"visibility\":\"FRIENDS\",\"placeProposalId\":\"" + proposalId
                        + "\",\"content\":\"Không gian yên tĩnh, phù hợp học nhóm\",\"review\":{\"authorScore\":5}}");

        // AT-02: while PENDING_PLACE, author sees OWNER_STATE only; guest, stranger, and admin get 404
        CurrentUserContext.setForTests("proposer-1", List.of("USER"));
        mvc.perform(get("/api/posts/" + shareId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.publishStatus").value("PENDING_PLACE"))
                .andExpect(jsonPath("$.data.accessMode").value("OWNER_STATE"));

        CurrentUserContext.clearForTests();
        mvc.perform(get("/api/posts/" + shareId)).andExpect(status().isNotFound());
        CurrentUserContext.setForTests("stranger-1", List.of("USER"));
        mvc.perform(get("/api/posts/" + reviewId)).andExpect(status().isNotFound());
        CurrentUserContext.setForTests("admin-1", List.of("ADMIN"));
        mvc.perform(get("/api/posts/" + shareId)).andExpect(status().isNotFound());

        assertThat(count("places")).isZero();
        assertThat(count("post_outbox")).isZero();
        assertThat(count("review_creation_ledger")).isZero();

        // AT-03: approve + retry with same key + retry with new key + opposite decision (409) + key reuse (409)
        CurrentUserContext.setForTests("admin-1", List.of("ADMIN"));
        String firstApproveBody = mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s2-approve-1")
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String placeId = mapper.readTree(firstApproveBody).path("data").path("placeId").asText();
        assertThat(placeId).isNotBlank();

        mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s2-approve-1")
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.placeId").value(placeId));

        mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s2-approve-2")
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.placeId").value(placeId));

        mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s2-opposite")
                        .contentType("application/json")
                        .content("{\"decision\":\"REJECT\",\"reason\":\"Changed mind\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROPOSAL_ALREADY_DECIDED"));

        mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s2-approve-1")
                        .contentType("application/json")
                        .content("{\"decision\":\"REJECT\",\"reason\":\"Reused key\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        // Drain worker twice -> still exactly 1 Place, each Post published once, 1 ledger entry, 2 outbox events
        processor.drain();
        processor.drain();

        assertThat(count("places")).isEqualTo(1);
        assertThat(count("proposal_post_jobs")).isEqualTo(1);
        assertThat(postState(shareId)).isEqualTo("PUBLISHED");
        assertThat(postState(reviewId)).isEqualTo("PUBLISHED");
        assertThat(count("review_creation_ledger")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from post_outbox where event_type='POST_CREATED'", Long.class)).isEqualTo(2);
        // Notifications: one for the decision (replays add none), one per published pending Post.
        assertThat(jdbc.queryForObject("select count(*) from post_outbox where event_type='PROPOSAL_DECIDED'", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from post_outbox where event_type='PENDING_POST_PUBLISHED'", Long.class)).isEqualTo(2);

        KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), any())).thenReturn(CompletableFuture.completedFuture(null));
        var publisher = new PostOutboxPublisher(jdbc, kafka, mapper, schema);
        tx.executeWithoutResult(s -> {
            try { publisher.publish(); } catch (Exception ex) { throw new IllegalStateException(ex); }
        });
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(kafka, times(2)).send(org.mockito.ArgumentMatchers.eq(KafkaTopics.POST_CREATED), anyString(), events.capture());
        assertThat(events.getAllValues()).allSatisfy(event -> assertThat(event).isInstanceOf(PostCreatedEvent.class));
        verify(kafka, times(3)).send(org.mockito.ArgumentMatchers.eq(KafkaTopics.PLACE_MODERATION), anyString(), any());

        // AT-42 + SE214-37 integration: Guest reads approved Place coordinates & published Place posts without auth
        CurrentUserContext.clearForTests();
        mvc.perform(get("/api/places/" + placeId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(placeId))
                .andExpect(jsonPath("$.data.location.address").value("227 Nguyễn Văn Cừ, Q.5, TP.HCM"))
                .andExpect(jsonPath("$.data.location.latitude").value(10.7735))
                .andExpect(jsonPath("$.data.location.longitude").value(106.659));

        String placePostsBody = mvc.perform(get("/api/places/" + placeId + "/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode items = mapper.readTree(placePostsBody).path("data").path("content");
        assertThat(items).hasSize(2);
        assertThat(items).anySatisfy(item -> {
            assertThat(item.path("postId").asText()).isEqualTo(shareId);
            assertThat(item.path("postType").asText()).isEqualTo("SHARE");
            assertThat(item.path("accessMode").asText()).isEqualTo("FULL");
        });
        assertThat(items).anySatisfy(item -> {
            assertThat(item.path("postId").asText()).isEqualTo(reviewId);
            assertThat(item.path("postType").asText()).isEqualTo("REVIEW");
            assertThat(item.path("accessMode").asText()).isEqualTo("ANONYMOUS_READ_ONLY");
            assertThat(item.path("author").isNull()).isTrue();
            assertThat(item.path("authorDisplay").asText()).isEqualTo("Người dùng ẩn danh");
        });
    }

    /** Kịch bản 3a (AT-04): Admin từ chối đề xuất -> bài chờ sang DISCARDED, không tạo Place, phát POST_DISCARDED. */
    @Test
    @SuppressWarnings("unchecked")
    void scenario3a_rejectProposalDiscardsPendingPostsAndDispatchesNotificationEvent() throws Exception {
        String proposalId = createProposal("g2-s3a-prop",
                "{\"name\":\"Địa điểm không tồn tại\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],"
                        + "\"address\":\"999 Đường Ảo\",\"latitude\":10.77,\"longitude\":106.66}");
        String shareId = createPendingPost("g2-s3a-share",
                "{\"postType\":\"SHARE\",\"visibility\":\"PUBLIC\",\"placeProposalId\":\"" + proposalId + "\",\"content\":\"Share chờ duyệt\"}");
        String reviewId = createPendingPost("g2-s3a-review",
                "{\"postType\":\"REVIEW\",\"visibility\":\"PUBLIC\",\"placeProposalId\":\"" + proposalId
                        + "\",\"content\":\"Review chờ duyệt\",\"review\":{\"authorScore\":4}}");

        CurrentUserContext.setForTests("admin-1", List.of("ADMIN"));
        mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s3a-reject")
                        .contentType("application/json")
                        .content("{\"decision\":\"REJECT\",\"reason\":\"Không xác minh được địa điểm\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectionReason").value("Không xác minh được địa điểm"));

        processor.drain();
        processor.drain();

        assertThat(count("places")).isZero();
        assertThat(postState(shareId)).isEqualTo("DISCARDED");
        assertThat(postState(reviewId)).isEqualTo("DISCARDED");
        assertThat(count("review_creation_ledger")).isZero();

        // Discarded posts remain inaccessible to other users
        CurrentUserContext.setForTests("stranger-1", List.of("USER"));
        mvc.perform(get("/api/posts/" + shareId)).andExpect(status().isNotFound());
        mvc.perform(get("/api/posts/" + reviewId)).andExpect(status().isNotFound());

        KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), any())).thenReturn(CompletableFuture.completedFuture(null));
        var publisher = new PostOutboxPublisher(jdbc, kafka, mapper, schema);
        tx.executeWithoutResult(s -> {
            try { publisher.publish(); } catch (Exception ex) { throw new IllegalStateException(ex); }
        });

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(kafka, times(2)).send(org.mockito.ArgumentMatchers.eq(KafkaTopics.POST_DISCARDED), anyString(), events.capture());
        assertThat(events.getAllValues()).allSatisfy(event -> assertThat(event).isInstanceOfSatisfying(PostDiscardedEvent.class, discarded -> {
            assertThat(discarded.recipientId()).isEqualTo("proposer-1");
            assertThat(discarded.reasonCode()).isEqualTo("PROPOSAL_REJECTED");
            assertThat(discarded.reason()).isEqualTo("Không xác minh được địa điểm");
            assertThat(discarded.retryAt()).isNull();
        }));
    }

    /** Kịch bản 3b (AT-22): REVIEW chờ vi phạm cooldown 30 ngày tại thời điểm duyệt -> DISCARDED + POST_DISCARDED có retryAt. */
    @Test
    @SuppressWarnings("unchecked")
    void scenario3b_pendingReviewViolating30DayCooldownIsDiscardedWithRetryAt() throws Exception {
        String proposalId = createProposal("g2-s3b-prop",
                "{\"name\":\"Quán Trà Sữa G2\",\"primaryCategoryId\":\"cafe\",\"imageIds\":[\"img-prop-1\"],"
                        + "\"address\":\"15 Trần Hưng Đạo, Q.1\",\"latitude\":10.768,\"longitude\":106.695}");

        String firstReviewId = createPendingPost("g2-s3b-r1",
                "{\"postType\":\"REVIEW\",\"visibility\":\"PUBLIC\",\"placeProposalId\":\"" + proposalId
                        + "\",\"content\":\"Review đầu tiên hợp lệ\",\"review\":{\"authorScore\":5}}");
        String secondReviewId = createPendingPost("g2-s3b-r2",
                "{\"postType\":\"REVIEW\",\"visibility\":\"PUBLIC\",\"placeProposalId\":\"" + proposalId
                        + "\",\"content\":\"Review thứ hai vi phạm cooldown 30 ngày\",\"review\":{\"authorScore\":4}}");
        // Guarantee deterministic oldest-first order (firstReviewId older than secondReviewId)
        jdbc.update("update posts set created_at = ? where id = ?", Timestamp.from(now.minusSeconds(60)), firstReviewId);
        jdbc.update("update posts set created_at = ? where id = ?", Timestamp.from(now.minusSeconds(10)), secondReviewId);

        CurrentUserContext.setForTests("admin-1", List.of("ADMIN"));
        mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s3b-approve")
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        processor.drain();
        // Extra drain verifies discarded REVIEW is never auto-published later
        processor.drain();

        assertThat(postState(firstReviewId)).isEqualTo("PUBLISHED");
        assertThat(postState(secondReviewId)).isEqualTo("DISCARDED");
        assertThat(count("review_creation_ledger")).isEqualTo(1);

        KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), any())).thenReturn(CompletableFuture.completedFuture(null));
        var publisher = new PostOutboxPublisher(jdbc, kafka, mapper, schema);
        tx.executeWithoutResult(s -> {
            try { publisher.publish(); } catch (Exception ex) { throw new IllegalStateException(ex); }
        });

        verify(kafka, times(1)).send(org.mockito.ArgumentMatchers.eq(KafkaTopics.POST_CREATED),
                org.mockito.ArgumentMatchers.eq(firstReviewId), any(PostCreatedEvent.class));
        ArgumentCaptor<Object> discardedCaptor = ArgumentCaptor.forClass(Object.class);
        verify(kafka, times(1)).send(org.mockito.ArgumentMatchers.eq(KafkaTopics.POST_DISCARDED),
                org.mockito.ArgumentMatchers.eq(secondReviewId), discardedCaptor.capture());
        assertThat(discardedCaptor.getValue()).isInstanceOfSatisfying(PostDiscardedEvent.class, discarded -> {
            assertThat(discarded.postId()).isEqualTo(secondReviewId);
            assertThat(discarded.recipientId()).isEqualTo("proposer-1");
            assertThat(discarded.reasonCode()).isEqualTo("REVIEW_COOLDOWN");
            assertThat(discarded.retryAt()).isEqualTo(now.plus(Duration.ofDays(30)));
        });
    }

    /** Kịch bản 4 backend (AT-45, AT-42): đề xuất chỉ có địa chỉ khi Maps lỗi -> Admin bắt buộc bổ sung tọa độ trước khi duyệt. */
    @Test
    void scenario4_addressOnlyProposalReceivesAdminCoordinatesBeforeApproval() throws Exception {
        String proposalId = createProposal("g2-s4-addr-only",
                "{\"name\":\"Quán Ăn Fallback\",\"primaryCategoryId\":\"restaurant-food\",\"imageIds\":[\"img-prop-1\"],"
                        + "\"address\":\"42 Nguyễn Huệ, Q.1, TP.HCM\"}");

        CurrentUserContext.setForTests("admin-1", List.of("ADMIN"));
        mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s4-no-loc")
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_LOCATION"));
        assertThat(count("places")).isZero();

        String approvedBody = mvc.perform(post("/api/place-proposals/" + proposalId + "/decision")
                        .header("Idempotency-Key", "g2-s4-with-loc")
                        .contentType("application/json")
                        .content("{\"decision\":\"APPROVE\",\"location\":{\"address\":\"42 Nguyễn Huệ, Q.1, TP.HCM\","
                                + "\"latitude\":10.7743,\"longitude\":106.7038}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String placeId = mapper.readTree(approvedBody).path("data").path("placeId").asText();

        CurrentUserContext.clearForTests();
        mvc.perform(get("/api/places/" + placeId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Quán Ăn Fallback"))
                .andExpect(jsonPath("$.data.location.address").value("42 Nguyễn Huệ, Q.1, TP.HCM"))
                .andExpect(jsonPath("$.data.location.latitude").value(10.7743))
                .andExpect(jsonPath("$.data.location.longitude").value(106.7038));
    }
}
