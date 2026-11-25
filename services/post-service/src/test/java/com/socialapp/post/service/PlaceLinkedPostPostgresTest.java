package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.controller.PostController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.framework.ProxyFactory;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PlaceLinkedPostPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PostMediaClient media = mock(PostMediaClient.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private JdbcTemplate jdbc;
    private JdbcTemplate admin;
    private String schema;
    private PlaceLinkedPostService service;
    private MockMvc mvc;
    private DataSourceTransactionManager transactions;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "typed_post_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();
        var dataSource = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(dataSource);
        transactions = new DataSourceTransactionManager(dataSource);
        var target = new PlaceLinkedPostService(new PlaceLinkedPostRepository(jdbc, schema), media, accounts,
                relationships, mapper, Clock.fixed(now, ZoneOffset.UTC), new TransactionTemplate(transactions));
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        service = (PlaceLinkedPostService) proxy.getProxy();
        mvc = MockMvcBuilders.standaloneSetup(
                new PostController(mock(PostService.class), mapper, service),
                new com.socialapp.post.controller.ReviewController(service),
                new com.socialapp.post.controller.ShareController(service))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new com.socialapp.common.exception.GlobalExceptionHandler()).build();
        jdbc.update("insert into places(id,name,primary_category_id) values ('place','Cafe','cafe')");
        jdbc.update("insert into place_proposals(id,proposer_id,name,primary_category_id) values ('proposal','actor','Cafe','cafe')");
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, true));
        CurrentUserContext.setForTests("actor", List.of("USER"));
    }

    @AfterEach
    void cleanup() {
        CurrentUserContext.clearForTests();
        if (schema != null) admin.execute("drop schema " + schema + " cascade");
    }

    private JsonNode body(String type, boolean pending) throws Exception {
        return mapper.readTree("{\"postType\":\"" + type + "\",\"visibility\":\"FRIENDS\",\""
                + (pending ? "placeProposalId\":\"proposal" : "placeId\":\"place")
                + "\",\"content\":\"Nice cafe\"" + (type.equals("REVIEW") ? ",\"review\":{\"authorScore\":5}" : "") + "}");
    }

    @Test
    void httpCreationUsesAuthenticatedActorAndRejectsForgedAuthor() throws Exception {
        var request = (com.fasterxml.jackson.databind.node.ObjectNode) body("SHARE", false);
        mvc.perform(post("/api/posts").header("Idempotency-Key", "http-create")
                        .contentType("application/json").content(request.toString()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.postType").value("SHARE"));
        assertThat(jdbc.queryForObject("select author_id from posts", String.class)).isEqualTo("actor");
        request.put("authorId", "someone-else");
        mvc.perform(post("/api/posts").header("Idempotency-Key", "http-forged")
                        .contentType("application/json").content(request.toString()))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVALID_POST_PAYLOAD"));
        assertThat(count("posts")).isEqualTo(1);
    }

    @Test
    void publishedReviewIsAtomicAndReplayDoesNotAddLedgerOrEvent() throws Exception {
        JsonNode body = body("REVIEW", false);
        var first = service.create(body, "request");
        assertThat(first.path("publishStatus").asText()).isEqualTo("PUBLISHED");
        assertThat(service.create(body, "request")).isEqualTo(first);
        assertThat(count("posts")).isEqualTo(1);
        assertThat(count("review_data")).isEqualTo(1);
        assertThat(count("review_creation_ledger")).isEqualTo(1);
        assertThat(count("post_outbox")).isEqualTo(1);
        assertThat(service.read(first.path("postId").asText(), "actor").orElseThrow().path("review").path("authorScore").asInt()).isEqualTo(5);
        ((com.fasterxml.jackson.databind.node.ObjectNode) body).put("content", "Changed");
        assertCode(() -> service.create(body, "request"), "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void replayAfterMediaBecomesUnavailableReturnsStoredResponseWithoutCallingMediaService() throws Exception {
        var request = (com.fasterxml.jackson.databind.node.ObjectNode) body("SHARE", false);
        request.putArray("mediaIds").add("image");
        when(media.get("image")).thenReturn(ApiResponse.success(
                new PostMediaClient.Media("image", "actor", "https://media/image.jpg", "image/jpeg")));

        JsonNode first = service.create(request, "media-replay");
        when(media.get("image")).thenThrow(new IllegalStateException("media service unavailable"));

        JsonNode replay = service.create(request, "media-replay");

        assertThat(replay).isEqualTo(first);
        var changedPayload = request.deepCopy();
        changedPayload.put("content", "Different payload");
        assertCode(() -> service.create(changedPayload, "media-replay"), "IDEMPOTENCY_KEY_REUSED");
        assertThat(count("posts")).isEqualTo(1);
        verify(media, times(1)).get("image");
    }

    @Test
    void proposalPostIsOwnerStateOnlyAndDoesNotPublishAnyEvent() throws Exception {
        String id = service.create(body("REVIEW", true), "pending").path("postId").asText();
        mvc.perform(get("/api/posts/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessMode").value("OWNER_STATE"))
                .andExpect(jsonPath("$.data.author").doesNotExist())
                .andExpect(jsonPath("$.data.mediaUrls").doesNotExist());
        CurrentUserContext.setForTests("other", List.of("ADMIN"));
        mvc.perform(get("/api/posts/" + id)).andExpect(status().isNotFound());
        assertThat(count("post_outbox")).isZero();
        assertThat(count("review_creation_ledger")).isZero();
        assertThat(count("places")).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,SHARE,true", "ACTIVE,REVIEW,true", "TEMPORARILY_CLOSED,SHARE,true",
            "TEMPORARILY_CLOSED,REVIEW,false", "PERMANENTLY_CLOSED,SHARE,false", "PERMANENTLY_CLOSED,REVIEW,false",
            "RELOCATED,SHARE,false", "RELOCATED,REVIEW,false"})
    void placeStatusDecisionTable(String status, String type, boolean allowed) throws Exception {
        jdbc.update("update places set business_status=?", status);
        var request = body(type, false);
        if (allowed) assertThat(service.create(request, "status").path("publishStatus").asText()).isEqualTo("PUBLISHED");
        else {
            assertCode(() -> service.create(request, "status"), "PLACE_CLOSED");
            assertThat(count("posts")).isZero();
        }
    }

    @Test
    void foreignOrDecidedProposalAndArchivedPlaceAreRejected() throws Exception {
        JsonNode pending = body("SHARE", true);
        jdbc.update("update place_proposals set proposer_id='other'");
        assertCode(() -> service.create(pending, "foreign"), "PERMISSION_DENIED");
        jdbc.update("update place_proposals set proposer_id='actor',status='REJECTED'");
        assertCode(() -> service.create(pending, "decided"), "PROPOSAL_ALREADY_DECIDED");
        jdbc.update("update places set record_status='ARCHIVED'");
        JsonNode atPlace = body("SHARE", false);
        assertCode(() -> service.create(atPlace, "archived"), "PLACE_NOT_FOUND");
        assertThat(count("posts")).isZero();
    }

    @Test
    void inactiveActorAndForeignMediaAreRejectedBeforeAnyWrite() throws Exception {
        var request = (com.fasterxml.jackson.databind.node.ObjectNode) body("SHARE", false);
        when(accounts.get("actor")).thenReturn(ApiResponse.success(new PostAccountClient.Account("actor", "BANNED")));
        assertCode(() -> service.create(request, "inactive"), "PERMISSION_DENIED");
        when(accounts.get("actor")).thenReturn(ApiResponse.success(new PostAccountClient.Account("actor", "ACTIVE")));
        request.putArray("mediaIds").add("image");
        when(media.get("image")).thenReturn(ApiResponse.success(new PostMediaClient.Media("image", "other", "https://media/image", "image/jpeg")));
        assertCode(() -> service.create(request, "foreign-media"), "PERMISSION_DENIED");
        assertThat(count("posts")).isZero();
        assertThat(count("post_idempotency")).isZero();
    }

    @Test
    void friendsAndBlockAreCheckedOnDirectReads() throws Exception {
        String id = service.create(body("REVIEW", false), "read").path("postId").asText();
        assertThat(service.read(id, "friend").orElseThrow().path("author").path("id").asText()).isEqualTo("actor");
        when(relationships.get("actor", "stranger")).thenReturn(new PostRelationshipClient.Relationship(false, false));
        assertCode(() -> service.read(id, "stranger"), "RESOURCE_NOT_FOUND");
        when(relationships.get("actor", "blocked")).thenReturn(new PostRelationshipClient.Relationship(true, true));
        assertCode(() -> service.read(id, "blocked"), "RESOURCE_NOT_FOUND");
        assertCode(() -> service.read(id, null), "RESOURCE_NOT_FOUND");
    }

    @Test
    void cooldownSurvivesDeletionAndAllowsExactlyThirtyDays() throws Exception {
        var review = body("REVIEW", false);
        String id = service.create(review, "initial").path("postId").asText();
        jdbc.update("delete from posts where id=?", id);
        assertCode(() -> service.create(review, "too-soon"), "REVIEW_COOLDOWN");
        jdbc.update("update review_creation_ledger set created_at=?", java.sql.Timestamp.from(now.minusSeconds(30L*86400 - 1)));
        assertCode(() -> service.create(review, "one-second-before"), "REVIEW_COOLDOWN");
        jdbc.update("update review_creation_ledger set created_at=?", java.sql.Timestamp.from(now.minusSeconds(30L*86400)));
        assertThat(service.create(review, "exact-boundary").path("publishStatus").asText()).isEqualTo("PUBLISHED");
        assertThat(count("review_creation_ledger")).isEqualTo(2);
    }

    @Test
    void concurrentSameKeyCommitsOnePostAndOneEvent() throws Exception {
        var request = body("SHARE", false);
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        try {
            java.util.concurrent.Callable<JsonNode> create = () -> {
                CurrentUserContext.setForTests("actor", List.of("USER"));
                try {
                    ready.countDown();
                    if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
                    return service.create(request, "same-key");
                } finally { CurrentUserContext.clearForTests(); }
            };
            var first = executor.submit(create);
            var second = executor.submit(create);
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
            assertThat(count("posts")).isEqualTo(1);
            assertThat(count("post_outbox")).isEqualTo(1);
        } finally { executor.shutdownNow(); }
    }

    @Test
    void concurrentReviewsWithDifferentKeysStillRespectCooldown() throws Exception {
        var request = body("REVIEW", false);
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            java.util.function.Function<String, java.util.concurrent.Callable<Integer>> attempt = key -> () -> {
                CurrentUserContext.setForTests("actor", List.of("USER"));
                try {
                    ready.countDown();
                    if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
                    service.create(request, key);
                    return 1;
                } catch (PostPayloadFailure failure) {
                    assertThat(failure.code()).isEqualTo("REVIEW_COOLDOWN");
                    return 0;
                } finally { CurrentUserContext.clearForTests(); }
            };
            var first = executor.submit(attempt.apply("first"));
            var second = executor.submit(attempt.apply("second"));
            assertThat(first.get(20, TimeUnit.SECONDS) + second.get(20, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(count("posts")).isEqualTo(1);
            assertThat(count("review_creation_ledger")).isEqualTo(1);
        } finally { executor.shutdownNow(); }
    }

    @Test
    void ownMediaAndMatchingAttributesArePersistedButUnknownAttributesAreRejected() throws Exception {
        jdbc.update("insert into attribute_definitions(id,name) values ('quality','Quality')");
        jdbc.update("insert into category_attributes(category_id,attribute_id) values ('cafe','quality')");
        String longMediaUrl = "https://media/" + "a".repeat(500);
        when(media.get("image")).thenReturn(ApiResponse.success(new PostMediaClient.Media("image", "actor", longMediaUrl, "image/jpeg")));
        var request = (com.fasterxml.jackson.databind.node.ObjectNode) body("REVIEW", false);
        request.putArray("mediaIds").add("image");
        ((com.fasterxml.jackson.databind.node.ObjectNode) request.path("review")).putArray("attributes")
                .addObject().put("attributeId", "quality").put("score", 4);
        String id = service.create(request, "media").path("postId").asText();
        JsonNode read = service.read(id, "actor").orElseThrow();
        assertThat(read.path("mediaUrls").get(0).asText()).isEqualTo(longMediaUrl);
        assertThat(read.path("review").path("attributes").get(0).path("score").asInt()).isEqualTo(4);

        var pending = (com.fasterxml.jackson.databind.node.ObjectNode) body("REVIEW", true);
        ((com.fasterxml.jackson.databind.node.ObjectNode) pending.path("review")).putArray("attributes")
                .addObject().put("attributeId", "wrong-category").put("score", 4);
        assertCode(() -> service.create(pending, "wrong-attribute"), "INVALID_ATTRIBUTE");
        assertThat(count("posts")).isEqualTo(1);
    }

    @Test
    void legacyReadAndInteractionPathsCannotExposePendingPost() throws Exception {
        String id = service.create(body("REVIEW", true), "pending-hidden").path("postId").asText();
        try (var factory = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(com.socialapp.post.entity.Post.class)
                .setPhysicalNamingStrategy(new org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", System.getenv("POST_TEST_POSTGRES_URL"))
                .setProperty("hibernate.connection.username", System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres"))
                .setProperty("hibernate.connection.password", System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", ""))
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory(); var session = factory.openSession()) {
            var repository = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(session)
                    .getRepository(com.socialapp.post.repository.PostRepository.class);
            var legacy = new PostService(repository, null, null, null);
            assertThatThrownBy(() -> legacy.getVisiblePost(id, "actor"))
                    .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
            assertThat(legacy.getVisiblePostsByIds(List.of(id), "actor")).isEmpty();
            assertThat(legacy.getPostsByIds(List.of(id))).isEmpty();
            assertThat(legacy.searchPublicPosts("Cafe", org.springframework.data.domain.PageRequest.of(0, 20)).getContent()).isEmpty();
            var authorPage = legacy.getPostsByAuthor("actor", org.springframework.data.domain.PageRequest.of(0, 20));
            assertThat(authorPage.getContent()).isEmpty();
            assertThat(authorPage.getTotalElements()).isZero();
            assertThat(legacy.commentAccess(id, "actor").accessible()).isFalse();
            assertThat(legacy.commentReadAccess(id, "actor").accessible()).isFalse();
        }
    }

    @Test
    void permanentlyClosedPlaceKeepsCommentHistoryReadableButRejectsNewComments() throws Exception {
        String id = service.create(body("REVIEW", false), "closed-history").path("postId").asText();
        jdbc.update("update places set business_status='PERMANENTLY_CLOSED'");
        try (var factory = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(com.socialapp.post.entity.Post.class)
                .setPhysicalNamingStrategy(new org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", System.getenv("POST_TEST_POSTGRES_URL"))
                .setProperty("hibernate.connection.username", System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres"))
                .setProperty("hibernate.connection.password", System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", ""))
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory(); var session = factory.openSession()) {
            var repository = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(session)
                    .getRepository(com.socialapp.post.repository.PostRepository.class);
            var legacy = new PostService(repository, null, null, null);
            assertThat(legacy.commentReadAccess(id, "actor").accessible()).isTrue();
            assertThat(legacy.commentAccess(id, "actor").accessible()).isFalse();
            jdbc.update("update places set business_status='ACTIVE'");
            assertThat(legacy.commentAccess(id, "actor").accessible()).isTrue();
        }
    }

    @Test
    void reactionCounterIsAtomicOrderIndependentAndNotOverwrittenByStalePostSave() throws Exception {
        String id = service.create(body("SHARE", false), "reaction-counter").path("postId").asText();
        try (var factory = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(com.socialapp.post.entity.Post.class)
                .setPhysicalNamingStrategy(new org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", System.getenv("POST_TEST_POSTGRES_URL"))
                .setProperty("hibernate.connection.username", System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres"))
                .setProperty("hibernate.connection.password", System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", ""))
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory(); var session = factory.openSession()) {
            var repository = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(session)
                    .getRepository(com.socialapp.post.repository.PostRepository.class);
            var tx = session.beginTransaction();
            var stale = repository.findById(id).orElseThrow();
            assertThat(repository.addReactionDelta(id, 1)).isEqualTo(1);
            assertThat(repository.addReactionDelta(id, 1)).isEqualTo(1);
            stale.setContent("edited while reactions arrived");
            repository.save(stale);
            session.flush();
            tx.commit();
        }
        assertThat(jdbc.queryForObject("select reaction_count from posts where id=?", Integer.class, id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select content from posts where id=?", String.class, id))
                .isEqualTo("edited while reactions arrived");
        jdbc.update("update posts set reaction_count=0 where id=?", id);
        try (var factory = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(com.socialapp.post.entity.Post.class)
                .setPhysicalNamingStrategy(new org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", System.getenv("POST_TEST_POSTGRES_URL"))
                .setProperty("hibernate.connection.username", System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres"))
                .setProperty("hibernate.connection.password", System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", ""))
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory(); var session = factory.openSession()) {
            var repository = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(session)
                    .getRepository(com.socialapp.post.repository.PostRepository.class);
            var tx = session.beginTransaction();
            // Removal delivered before its add: the stored sum dips to -1 (read as 0) ...
            repository.addReactionDelta(id, -1);
            tx.commit();
            session.clear();
            assertThat(jdbc.queryForObject("select reaction_count from posts where id=?", Integer.class, id)).isEqualTo(-1);
            assertThat(repository.findById(id).orElseThrow().getReactionCount()).isZero();
            // ... and the late +1 brings it back to 0, matching the 0 reactions actually stored.
            tx = session.beginTransaction();
            repository.addReactionDelta(id, 1);
            tx.commit();
        }
        assertThat(jdbc.queryForObject("select reaction_count from posts where id=?", Integer.class, id)).isZero();
    }

    @Test
    void recentByAuthorQueryFiltersPrivacyInSqlNewestFirst() throws Exception {
        String id = service.create(body("SHARE", false), "recent-author").path("postId").asText();
        try (var factory = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(com.socialapp.post.entity.Post.class)
                .setPhysicalNamingStrategy(new org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", System.getenv("POST_TEST_POSTGRES_URL"))
                .setProperty("hibernate.connection.username", System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres"))
                .setProperty("hibernate.connection.password", System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", ""))
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory(); var session = factory.openSession()) {
            var repository = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(session)
                    .getRepository(com.socialapp.post.repository.PostRepository.class);
            var post = repository.findById(id).orElseThrow();
            var newestFirst = org.springframework.data.domain.PageRequest.of(0, 20,
                    org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt", "id"));
            var own = java.util.EnumSet.of(post.getPrivacy());
            var others = java.util.EnumSet.complementOf(own);
            assertThat(repository.findByAuthorIdAndPrivacyIn(post.getAuthorId(), own, newestFirst).getContent())
                    .extracting(com.socialapp.post.entity.Post::getId).containsExactly(id);
            assertThat(repository.findByAuthorIdAndPrivacyIn(post.getAuthorId(), others, newestFirst).getContent()).isEmpty();
        }
    }

    @Test
    void rollbackOnLateFailureLeavesNoPostOrLedger() throws Exception {
        jdbc.execute("alter table post_outbox add constraint reject_test_event check (false)");
        var request = body("REVIEW", false);
        assertThatThrownBy(() -> service.create(request, "rollback")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(count("posts")).isZero();
        assertThat(count("review_creation_ledger")).isZero();
        assertThat(count("post_idempotency")).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void outboxKeepsFailedEventForRetryAndMarksAcknowledgedDelivery() throws Exception {
        service.create(body("SHARE", false), "outbox");
        org.springframework.kafka.core.KafkaTemplate<String,Object> kafka = mock(org.springframework.kafka.core.KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), any())).thenReturn(java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("broker unavailable")));
        var proxy = new ProxyFactory(new PostOutboxPublisher(jdbc, kafka, mapper, schema));
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        var publisher = (PostOutboxPublisher) proxy.getProxy();
        assertThatThrownBy(publisher::publish).isInstanceOf(java.util.concurrent.ExecutionException.class);
        assertThat(jdbc.queryForObject("select count(*) from post_outbox where published_at is null", Long.class)).isEqualTo(1);
        when(kafka.send(anyString(), anyString(), any())).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(null));
        publisher.publish();
        publisher.publish();
        assertThat(jdbc.queryForObject("select count(*) from post_outbox where published_at is null", Long.class)).isZero();
        verify(kafka, times(2)).send(anyString(), anyString(), any());
    }

    @Test
    void cooldownAllowsDifferentPlacesAndAuthors() throws Exception {
        jdbc.update("insert into places(id,name,primary_category_id) values ('place2','Cafe 2','cafe')");
        var review1 = body("REVIEW", false);
        var review2 = mapper.readTree("{\"postType\":\"REVIEW\",\"visibility\":\"FRIENDS\",\"placeId\":\"place2\",\"content\":\"Place 2\",\"review\":{\"authorScore\":4}}");

        // Same author creates review at place 1 -> success
        assertThat(service.create(review1, "cd-p1").path("publishStatus").asText()).isEqualTo("PUBLISHED");

        // Same author creates review at place 2 on same day -> success (different place)
        assertThat(service.create(review2, "cd-p2").path("publishStatus").asText()).isEqualTo("PUBLISHED");

        // Different author creates review at place 1 on same day -> success (different author)
        CurrentUserContext.setForTests("author2", List.of("USER"));
        when(accounts.get("author2")).thenReturn(ApiResponse.success(new PostAccountClient.Account("author2", "ACTIVE")));
        assertThat(service.create(review1, "cd-a2").path("publishStatus").asText()).isEqualTo("PUBLISHED");

        assertThat(count("review_creation_ledger")).isEqualTo(3);
    }

    @Test
    void reviewEditLimitMaxTwoEditsAndAuditHistory() throws Exception {
        jdbc.update("insert into attribute_definitions(id,name) values ('quality','Quality')");
        jdbc.update("insert into category_attributes(category_id,attribute_id) values ('cafe','quality')");

        String id = service.create(body("REVIEW", false), "create-rev").path("postId").asText();
        assertThat(count("review_revision_history")).isZero();

        // Edit 1: content and authorScore
        var patch1 = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Better coffee\",\"authorScore\":4}");
        var res1 = service.updateReview(id, patch1, "edit-1");
        assertThat(res1.path("editCount").asInt()).isEqualTo(1);
        assertThat(res1.path("remainingEdits").asInt()).isEqualTo(1);
        assertThat(res1.path("version").asInt()).isEqualTo(2);
        assertThat(res1.path("ratingRecalculation").asText()).isEqualTo("NOT_NEEDED");

        assertThat(count("review_revision_history")).isEqualTo(1);
        var rev1 = jdbc.queryForMap("select * from review_revision_history where post_id=? and revision_no=1", id);
        assertThat(rev1.get("changed_fields")).isEqualTo("content,authorScore");
        assertThat(rev1.get("actor_id")).isEqualTo("actor");

        // Edit 2: attributes
        var patch2 = mapper.readTree("{\"expectedVersion\":2,\"attributes\":[{\"attributeId\":\"quality\",\"score\":4}]}");
        var res2 = service.updateReview(id, patch2, "edit-2");
        assertThat(res2.path("editCount").asInt()).isEqualTo(2);
        assertThat(res2.path("remainingEdits").asInt()).isZero();
        assertThat(res2.path("version").asInt()).isEqualTo(3);
        assertThat(res2.path("ratingRecalculation").asText()).isEqualTo("NOT_NEEDED");

        assertThat(count("review_revision_history")).isEqualTo(2);
        var rev2 = jdbc.queryForMap("select * from review_revision_history where post_id=? and revision_no=2", id);
        assertThat(rev2.get("changed_fields")).isEqualTo("attributes");

        // Edit 3: rejected with REVIEW_EDIT_LIMIT_REACHED
        var patch3 = mapper.readTree("{\"expectedVersion\":3,\"content\":\"Third edit attempt\"}");
        assertCode(() -> service.updateReview(id, patch3, "edit-3"), "REVIEW_EDIT_LIMIT_REACHED");

        assertThat(count("review_revision_history")).isEqualTo(2);
        assertThat(jdbc.queryForObject("select edit_count from review_data where post_id=?", Integer.class, id)).isEqualTo(2);

        // Verify read contains updated data
        JsonNode read = service.read(id, "actor").orElseThrow();
        assertThat(read.path("content").asText()).isEqualTo("Better coffee");
        assertThat(read.path("review").path("authorScore").asInt()).isEqualTo(4);
        assertThat(read.path("review").path("attributes").get(0).path("attributeId").asText()).isEqualTo("quality");
        assertThat(read.path("review").path("attributes").get(0).path("score").asInt()).isEqualTo(4);
        assertThat(read.path("editCount").asInt()).isEqualTo(2);
    }

    @Test
    void reviewNoOpEditDoesNotConsumeEditLimit() throws Exception {
        String id = service.create(body("REVIEW", false), "create-noop").path("postId").asText();

        // No-op edit: same content and same authorScore
        var noop = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Nice cafe\",\"authorScore\":5}");
        var resNoop = service.updateReview(id, noop, "noop-1");
        assertThat(resNoop.path("editCount").asInt()).isZero();
        assertThat(resNoop.path("remainingEdits").asInt()).isEqualTo(2);
        assertThat(resNoop.path("version").asInt()).isEqualTo(1);
        assertThat(resNoop.path("ratingRecalculation").asText()).isEqualTo("NOT_NEEDED");

        assertThat(count("review_revision_history")).isZero();
        assertThat(jdbc.queryForObject("select edit_count from review_data where post_id=?", Integer.class, id)).isZero();

        // 2 real edits are still allowed
        var edit1 = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Edit 1\"}");
        assertThat(service.updateReview(id, edit1, "real-1").path("editCount").asInt()).isEqualTo(1);

        var edit2 = mapper.readTree("{\"expectedVersion\":2,\"content\":\"Edit 2\"}");
        assertThat(service.updateReview(id, edit2, "real-2").path("editCount").asInt()).isEqualTo(2);

        // 3rd real edit is rejected
        var edit3 = mapper.readTree("{\"expectedVersion\":3,\"content\":\"Edit 3\"}");
        assertCode(() -> service.updateReview(id, edit3, "real-3"), "REVIEW_EDIT_LIMIT_REACHED");
    }

    @Test
    void reviewEditReplayAndReusedKey() throws Exception {
        String id = service.create(body("REVIEW", false), "create-idemp").path("postId").asText();
        var patch = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Edited once\"}");

        var first = service.updateReview(id, patch, "key-update");
        assertThat(first.path("editCount").asInt()).isEqualTo(1);

        // Same key + same payload -> cached response, no new edit counted
        var replay = service.updateReview(id, patch, "key-update");
        assertThat(replay).isEqualTo(first);
        assertThat(count("review_revision_history")).isEqualTo(1);

        // Same key + different payload -> 409 IDEMPOTENCY_KEY_REUSED
        var different = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Different payload\"}");
        assertCode(() -> service.updateReview(id, different, "key-update"), "IDEMPOTENCY_KEY_REUSED");

        // Same key + same payload but different review -> 409 IDEMPOTENCY_KEY_REUSED
        jdbc.update("insert into places(id,name,primary_category_id) values ('place-idemp-2','Cafe 2','cafe')");
        var body2 = mapper.readTree("{\"postType\":\"REVIEW\",\"visibility\":\"FRIENDS\",\"placeId\":\"place-idemp-2\",\"content\":\"Nice cafe 2\",\"review\":{\"authorScore\":5}}");
        String id2 = service.create(body2, "create-idemp-2").path("postId").asText();
        assertCode(() -> service.updateReview(id2, patch, "key-update"), "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void reviewEditSecurityAndImmutabilityChecks() throws Exception {
        String id = service.create(body("REVIEW", false), "create-sec").path("postId").asText();

        // 0. Missing expectedVersion is rejected per OpenAPI PB-02
        var noVer = mapper.readTree("{\"content\":\"Missing expectedVersion\"}");
        assertCode(() -> service.updateReview(id, noVer, "sec-no-ver"), "INVALID_POST_PAYLOAD");

        // 0.1 mediaIds is forbidden on review patch per OpenAPI PB-02
        var withMedia = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Edit\",\"mediaIds\":[\"m1\"]}");
        assertCode(() -> service.updateReview(id, withMedia, "sec-media"), "INVALID_POST_PAYLOAD");

        // 1. Foreign user cannot edit
        CurrentUserContext.setForTests("hacker", List.of("USER"));
        when(accounts.get("hacker")).thenReturn(ApiResponse.success(new PostAccountClient.Account("hacker", "ACTIVE")));
        var patch = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Hacked\"}");
        assertCode(() -> service.updateReview(id, patch, "sec-foreign"), "PERMISSION_DENIED");
        CurrentUserContext.setForTests("actor", List.of("USER"));

        // 2. Immutable placeId
        var changePlace = mapper.readTree("{\"expectedVersion\":1,\"placeId\":\"other-place\",\"content\":\"Changed place\"}");
        assertCode(() -> service.updateReview(id, changePlace, "sec-place"), "IMMUTABLE_FIELD");

        // 3. Immutable postType
        var changeType = mapper.readTree("{\"expectedVersion\":1,\"postType\":\"SHARE\",\"content\":\"Changed type\"}");
        assertCode(() -> service.updateReview(id, changeType, "sec-type"), "IMMUTABLE_FIELD");

        // 4. Immutable visibility
        var changeVis = mapper.readTree("{\"expectedVersion\":1,\"visibility\":\"PUBLIC\",\"content\":\"Changed visibility\"}");
        assertCode(() -> service.updateReview(id, changeVis, "sec-vis"), "IMMUTABLE_FIELD");

        // 5. Inactive author
        when(accounts.get("actor")).thenReturn(ApiResponse.success(new PostAccountClient.Account("actor", "BANNED")));
        assertCode(() -> service.updateReview(id, patch, "sec-banned"), "PERMISSION_DENIED");
        when(accounts.get("actor")).thenReturn(ApiResponse.success(new PostAccountClient.Account("actor", "ACTIVE")));

        // 6. Stale version (concurrency)
        var staleVer = mapper.readTree("{\"expectedVersion\":999,\"content\":\"Stale\"}");
        assertCode(() -> service.updateReview(id, staleVer, "sec-ver"), "CONCURRENT_MODIFICATION");

        // 7. Invalid scores
        for (int invalidScore : new int[]{0, 6, -1}) {
            var badScore = mapper.readTree("{\"expectedVersion\":1,\"authorScore\":" + invalidScore + "}");
            assertCode(() -> service.updateReview(id, badScore, "sec-score-" + invalidScore), "INVALID_REVIEW_SCORE");
        }

        // 8. Invalid attribute (not in category)
        var badAttr = mapper.readTree("{\"expectedVersion\":1,\"attributes\":[{\"attributeId\":\"nonexistent\",\"score\":4}]}");
        assertCode(() -> service.updateReview(id, badAttr, "sec-attr"), "INVALID_ATTRIBUTE");

        // 9. Closed place
        jdbc.update("update places set business_status='PERMANENTLY_CLOSED'");
        assertCode(() -> service.updateReview(id, patch, "sec-closed"), "PLACE_CLOSED");
        jdbc.update("update places set business_status='ACTIVE'");

        // 10. Archived place
        jdbc.update("update places set record_status='ARCHIVED'");
        assertCode(() -> service.updateReview(id, patch, "sec-archived"), "PLACE_NOT_FOUND");
    }

    @Test
    void reviewConcurrentSecondEditRaceCondition() throws Exception {
        String id = service.create(body("REVIEW", false), "create-conc").path("postId").asText();
        // Consume 1st edit
        service.updateReview(id, mapper.readTree("{\"expectedVersion\":1,\"content\":\"Edit 1\"}"), "k-1");
        assertThat(jdbc.queryForObject("select edit_count from review_data where post_id=?", Integer.class, id)).isEqualTo(1);

        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            java.util.function.Function<String, java.util.concurrent.Callable<Integer>> attempt = key -> () -> {
                CurrentUserContext.setForTests("actor", List.of("USER"));
                try {
                    ready.countDown();
                    if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
                    service.updateReview(id, mapper.readTree("{\"expectedVersion\":2,\"content\":\"Concurrent edit " + key + "\"}"), key);
                    return 1;
                } catch (PostPayloadFailure failure) {
                    assertThat(failure.code()).isIn("REVIEW_EDIT_LIMIT_REACHED", "CONCURRENT_MODIFICATION");
                    return 0;
                } finally { CurrentUserContext.clearForTests(); }
            };
            var first = executor.submit(attempt.apply("c-first"));
            var second = executor.submit(attempt.apply("c-second"));
            assertThat(first.get(20, TimeUnit.SECONDS) + second.get(20, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select edit_count from review_data where post_id=?", Integer.class, id)).isEqualTo(2);
            assertThat(count("review_revision_history")).isEqualTo(2);
        } finally { executor.shutdownNow(); }
    }

    @Test
    void httpReviewPatchEndpoint() throws Exception {
        String id = service.create(body("REVIEW", false), "http-rev-create").path("postId").asText();

        // Successful PATCH /api/reviews/{id}
        mvc.perform(patch("/api/reviews/" + id)
                        .header("Idempotency-Key", "http-patch-1")
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"content\":\"Updated via HTTP\",\"authorScore\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.editCount").value(1))
                .andExpect(jsonPath("$.data.remainingEdits").value(1))
                .andExpect(jsonPath("$.data.ratingRecalculation").value("NOT_NEEDED"));

        // Missing Idempotency-Key -> 400
        mvc.perform(patch("/api/reviews/" + id)
                        .contentType("application/json")
                        .content("{\"content\":\"No key\"}"))
                .andExpect(status().isBadRequest());

        // Unauthenticated -> 401
        CurrentUserContext.clearForTests();
        mvc.perform(patch("/api/reviews/" + id)
                        .header("Idempotency-Key", "http-patch-unauth")
                        .contentType("application/json")
                        .content("{\"content\":\"Unauth\"}"))
                .andExpect(status().isUnauthorized());
    }

    private int shareEdits(String id) {
        return jdbc.queryForObject("select edit_count from posts where id=?", Integer.class, id);
    }

    @Test
    void shareHasTwoEditsSharedBetweenContentAndMediaAndNoOpIsFree() throws Exception {
        when(media.get("image")).thenReturn(ApiResponse.success(new PostMediaClient.Media("image", "actor", "https://media/image", "image/jpeg")));
        String id = service.create(body("SHARE", false), "share-create").path("postId").asText();

        // No-op save (same content) consumes nothing
        var noop = service.updateShare(id, mapper.readTree("{\"expectedVersion\":1,\"content\":\"Nice cafe\"}"), "share-noop");
        assertThat(noop.path("editCount").asInt()).isZero();
        assertThat(noop.path("version").asInt()).isEqualTo(1);
        assertThat(shareEdits(id)).isZero();

        // One save changing both content and media counts once
        var first = service.updateShare(id, mapper.readTree("{\"expectedVersion\":1,\"content\":\"Edit 1\",\"mediaIds\":[\"image\"]}"), "share-1");
        assertThat(first.path("editCount").asInt()).isEqualTo(1);
        assertThat(first.path("remainingEdits").asInt()).isEqualTo(1);
        assertThat(first.path("version").asLong()).isEqualTo(2);
        assertThat(shareEdits(id)).isEqualTo(1);
        assertThat(jdbc.queryForList("select media_url from post_media_urls where post_id=?", String.class, id)).containsExactly("https://media/image");

        // Stale expectedVersion is rejected with currentVersion and consumes nothing
        assertThatThrownBy(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":1,\"mediaIds\":[]}"), "share-stale"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                    assertThat(failure.code()).isEqualTo("CONCURRENT_MODIFICATION");
                    assertThat(failure.details()).containsEntry("currentVersion", 2L);
                });

        // Media-only change (mediaIds replaces the whole set) uses the shared second edit
        assertThat(service.updateShare(id, mapper.readTree("{\"expectedVersion\":2,\"mediaIds\":[]}"), "share-2").path("editCount").asInt()).isEqualTo(2);
        assertThat(count("post_media_urls")).isZero();

        // Third effective edit is rejected; a no-op is still accepted and the counter stays at 2
        assertThatThrownBy(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":3,\"content\":\"Edit 3\"}"), "share-3"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                    assertThat(failure.code()).isEqualTo("SHARE_EDIT_LIMIT_REACHED");
                    assertThat(failure.details()).containsEntry("editCount", 2);
                });
        assertThat(service.updateShare(id, mapper.readTree("{\"expectedVersion\":3,\"content\":\"Edit 1\"}"), "share-noop-2").path("editCount").asInt()).isEqualTo(2);
        assertThat(shareEdits(id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select content from posts where id=?", String.class, id)).isEqualTo("Edit 1");
        assertThat(count("review_revision_history")).isZero();
    }

    @Test
    void shareEditReplaySchemaPlaceAndOwnership() throws Exception {
        String id = service.create(body("SHARE", false), "share-create-2").path("postId").asText();
        var patch = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Edited once\"}");
        var first = service.updateShare(id, patch, "share-key");
        assertThat(service.updateShare(id, patch, "share-key")).isEqualTo(first);
        assertThat(shareEdits(id)).isEqualTo(1);
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":1,\"content\":\"Other\"}"), "share-key"), "IDEMPOTENCY_KEY_REUSED");
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":2,\"placeId\":\"place\",\"content\":\"x\"}"), "share-place"), "INVALID_POST_PAYLOAD");
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":2,\"postType\":\"SHARE\",\"content\":\"x\"}"), "share-type"), "INVALID_POST_PAYLOAD");
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"content\":\"x\"}"), "share-no-version"), "INVALID_POST_PAYLOAD");

        CurrentUserContext.setForTests("other", List.of("USER"));
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":2,\"content\":\"x\"}"), "share-foreign"), "PERMISSION_DENIED");
        CurrentUserContext.setForTests("actor", List.of("USER"));

        // TEMPORARILY_CLOSED still accepts SHARE edits; PERMANENTLY_CLOSED and archived Places block them
        jdbc.update("update places set business_status='TEMPORARILY_CLOSED'");
        assertThat(service.updateShare(id, mapper.readTree("{\"expectedVersion\":2,\"content\":\"Temp closed\"}"), "share-temp").path("editCount").asInt()).isEqualTo(2);
        jdbc.update("update posts set edit_count=1 where id=?", id);
        jdbc.update("update places set business_status='PERMANENTLY_CLOSED'");
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":3,\"content\":\"Closed\"}"), "share-closed"), "PLACE_CLOSED");
        jdbc.update("update places set business_status='ACTIVE', record_status='ARCHIVED'");
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":3,\"content\":\"Archived\"}"), "share-archived"), "PLACE_NOT_FOUND");
        jdbc.update("update places set record_status='ACTIVE'");

        String review = service.create(body("REVIEW", false), "share-review").path("postId").asText();
        assertCode(() -> service.updateShare(review, patch, "share-on-review"), "RESOURCE_NOT_FOUND");
        String pending = service.create(body("SHARE", true), "share-pending").path("postId").asText();
        assertCode(() -> service.updateShare(pending, patch, "share-pending-edit"), "RESOURCE_NOT_FOUND");
        jdbc.update("update posts set publish_status='DELETED' where id=?", id);
        assertCode(() -> service.updateShare(id, mapper.readTree("{\"expectedVersion\":3,\"content\":\"Deleted\"}"), "share-deleted"), "RESOURCE_NOT_FOUND");
        assertThat(shareEdits(id)).isEqualTo(1);
    }

    @Test
    void concurrentShareEditsNeverExceedTheLimit() throws Exception {
        String id = service.create(body("SHARE", false), "share-conc").path("postId").asText();
        service.updateShare(id, mapper.readTree("{\"expectedVersion\":1,\"content\":\"Edit 1\"}"), "share-conc-1");

        int threads = 6;
        var ready = new CountDownLatch(threads);
        var executor = Executors.newFixedThreadPool(threads);
        try {
            var results = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (int i = 0; i < threads; i++) {
                // two threads share one key with one payload: they must collapse into a single edit
                String key = i < 2 ? "share-same-key" : "share-key-" + i;
                String content = i < 2 ? "Same key" : "Concurrent " + i;
                results.add(executor.submit(() -> {
                    CurrentUserContext.setForTests("actor", List.of("USER"));
                    try {
                        ready.countDown();
                        if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test did not start");
                        service.updateShare(id, mapper.readTree("{\"expectedVersion\":2,\"content\":\"" + content + "\"}"), key);
                        return 1;
                    } catch (PostPayloadFailure failure) {
                        assertThat(failure.code()).isIn("SHARE_EDIT_LIMIT_REACHED", "CONCURRENT_MODIFICATION");
                        return 0;
                    } finally { CurrentUserContext.clearForTests(); }
                }));
            }
            for (var result : results) result.get(30, TimeUnit.SECONDS);
            assertThat(shareEdits(id)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select version from posts where id=?", Long.class, id)).isEqualTo(3);
        } finally { executor.shutdownNow(); }
    }

    @Test
    void httpSharePatchEndpoint() throws Exception {
        String id = service.create(body("SHARE", false), "http-share-create").path("postId").asText();
        mvc.perform(patch("/api/shares/" + id).header("Idempotency-Key", "http-share-1")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"content\":\"Updated via HTTP\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.postId").value(id))
                .andExpect(jsonPath("$.data.editCount").value(1))
                .andExpect(jsonPath("$.data.remainingEdits").value(1))
                .andExpect(jsonPath("$.data.version").value(2));
        mvc.perform(patch("/api/shares/" + id).contentType("application/json").content("{\"expectedVersion\":2,\"content\":\"No key\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/shares/" + id).header("Idempotency-Key", "http-share-place")
                        .contentType("application/json").content("{\"expectedVersion\":2,\"placeId\":\"elsewhere\",\"content\":\"x\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVALID_POST_PAYLOAD"));
        mvc.perform(patch("/api/shares/" + id).header("Idempotency-Key", "http-share-stale")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"content\":\"Stale\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"))
                .andExpect(jsonPath("$.details.currentVersion").value(2));
        mvc.perform(patch("/api/shares/" + id).header("Idempotency-Key", "http-share-2")
                        .contentType("application/json").content("{\"expectedVersion\":2,\"content\":\"Second\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.editCount").value(2));
        mvc.perform(patch("/api/shares/" + id).header("Idempotency-Key", "http-share-3")
                        .contentType("application/json").content("{\"expectedVersion\":3,\"content\":\"Third\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SHARE_EDIT_LIMIT_REACHED"))
                .andExpect(jsonPath("$.details.editCount").value(2));
    }

    @Test
    void temporarilyClosedPlaceAllowsShareKeepsExistingScoreAndRejectsReview() throws Exception {
        String reviewId = service.create(body("REVIEW", false), "temp-seed-review").path("postId").asText();
        jdbc.update("insert into community_ratings(review_post_id,rater_id,score) values (?,?,?)", reviewId, "rater-1", 4);
        jdbc.update("insert into place_rating_summary(place_id,rating,review_count,summary_version) values ('place',4.5000,1,2)");

        jdbc.update("update places set business_status='TEMPORARILY_CLOSED' where id='place'");
        assertThat(jdbc.queryForObject("select record_status from places where id='place'", String.class)).isEqualTo("ACTIVE");

        var shareResult = mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "temp-share")
                        .contentType("application/json")
                        .content(body("SHARE", false).toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.postType").value("SHARE"))
                .andExpect(jsonPath("$.data.publishStatus").value("PUBLISHED"))
                .andReturn();
        String shareId = mapper.readTree(shareResult.getResponse().getContentAsString()).path("data").path("postId").asText();

        // Existing score data and review remain untouched after creating SHARE on TEMPORARILY_CLOSED Place.
        var summary = jdbc.queryForMap("select rating, review_count, summary_version from place_rating_summary where place_id='place'");
        assertThat(((java.math.BigDecimal) summary.get("rating")).doubleValue()).isEqualTo(4.5);
        assertThat(((Number) summary.get("review_count")).intValue()).isEqualTo(1);
        assertThat(((Number) summary.get("summary_version")).longValue()).isEqualTo(2L);
        assertThat(count("review_data")).isEqualTo(1);
        assertThat(count("community_ratings")).isEqualTo(1);
        assertThat(service.read(shareId, "actor").orElseThrow().path("permissions").path("canComment").asBoolean()).isTrue();
        assertThat(service.read(shareId, "actor").orElseThrow().path("permissions").path("canReact").asBoolean()).isTrue();

        // New REVIEW is rejected with 409 PLACE_CLOSED and writes no rows.
        CurrentUserContext.setForTests("reviewer-2", List.of("USER"));
        mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "temp-review-blocked")
                        .contentType("application/json")
                        .content(body("REVIEW", false).toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"))
                .andExpect(jsonPath("$.details.businessStatus").value("TEMPORARILY_CLOSED"));
        assertThat(count("posts")).isEqualTo(2);
        assertThat(count("review_data")).isEqualTo(1);
        assertThat(count("review_creation_ledger")).isEqualTo(1);
    }

    @Test
    void permanentlyClosedPlaceKeepsHistoryReadableUnderPrivacyAndBlocksWritesAndInteractions() throws Exception {
        String friendsReviewId = service.create(body("REVIEW", false), "perm-seed-review").path("postId").asText();
        var publicShareReq = mapper.readTree("{\"postType\":\"SHARE\",\"visibility\":\"PUBLIC\",\"placeId\":\"place\",\"content\":\"Public share\"}");
        String publicShareId = service.create(publicShareReq, "perm-seed-share").path("postId").asText();

        jdbc.update("update places set business_status='PERMANENTLY_CLOSED' where id='place'");
        assertThat(jdbc.queryForObject("select record_status from places where id='place'", String.class)).isEqualTo("ACTIVE");
        assertThat(count("posts")).isEqualTo(2);
        assertThat(count("review_data")).isEqualTo(1);

        // Historical FRIENDS review stays readable to author and friends with interactive permissions disabled.
        JsonNode authorRead = service.read(friendsReviewId, "actor").orElseThrow();
        assertThat(authorRead.path("content").asText()).isEqualTo("Nice cafe");
        assertThat(authorRead.path("review").path("authorScore").asInt()).isEqualTo(5);
        assertThat(authorRead.path("permissions").path("canComment").asBoolean()).isFalse();
        assertThat(authorRead.path("permissions").path("canReact").asBoolean()).isFalse();
        assertThat(authorRead.path("permissions").path("canRate").asBoolean()).isFalse();

        when(relationships.get("actor", "friend")).thenReturn(new PostRelationshipClient.Relationship(false, true));
        assertThat(service.read(friendsReviewId, "friend").orElseThrow().path("permissions").path("canComment").asBoolean()).isFalse();

        // FRIENDS review must not leak to strangers, guests, or blocked viewers.
        when(relationships.get("actor", "stranger")).thenReturn(new PostRelationshipClient.Relationship(false, false));
        assertCode(() -> service.read(friendsReviewId, "stranger"), "RESOURCE_NOT_FOUND");
        assertCode(() -> service.read(friendsReviewId, null), "RESOURCE_NOT_FOUND");
        when(relationships.get("actor", "blocked")).thenReturn(new PostRelationshipClient.Relationship(true, true));
        assertCode(() -> service.read(friendsReviewId, "blocked"), "RESOURCE_NOT_FOUND");
        assertCode(() -> service.read(publicShareId, "blocked"), "RESOURCE_NOT_FOUND");

        // PUBLIC share remains readable to guests and non-blocked viewers with interactive permissions disabled.
        JsonNode guestPublicRead = service.read(publicShareId, null).orElseThrow();
        assertThat(guestPublicRead.path("content").asText()).isEqualTo("Public share");
        assertThat(guestPublicRead.path("permissions").path("canComment").asBoolean()).isFalse();
        assertThat(guestPublicRead.path("permissions").path("canReact").asBoolean()).isFalse();

        // Creating new SHARE/REVIEW and editing existing REVIEW/SHARE are rejected via HTTP without mutations.
        mvc.perform(post("/api/posts").header("Idempotency-Key", "perm-new-share")
                        .contentType("application/json").content(publicShareReq.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"))
                .andExpect(jsonPath("$.details.businessStatus").value("PERMANENTLY_CLOSED"));
        mvc.perform(post("/api/posts").header("Idempotency-Key", "perm-new-review")
                        .contentType("application/json").content(body("REVIEW", false).toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"))
                .andExpect(jsonPath("$.details.businessStatus").value("PERMANENTLY_CLOSED"));
        mvc.perform(patch("/api/reviews/" + friendsReviewId).header("Idempotency-Key", "perm-edit-review")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"content\":\"Edited after close\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"))
                .andExpect(jsonPath("$.details.businessStatus").value("PERMANENTLY_CLOSED"));
        mvc.perform(patch("/api/shares/" + publicShareId).header("Idempotency-Key", "perm-edit-share")
                        .contentType("application/json").content("{\"expectedVersion\":1,\"content\":\"Edited share after close\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"))
                .andExpect(jsonPath("$.details.businessStatus").value("PERMANENTLY_CLOSED"));
        mvc.perform(put("/api/posts/" + publicShareId)
                        .contentType("application/json").content("{\"content\":\"Edited share after close\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USE_TYPED_PATCH"));
        assertThat(count("posts")).isEqualTo(2);
        assertThat(count("review_revision_history")).isZero();
        assertThat(jdbc.queryForObject("select content from posts where id=?", String.class, friendsReviewId)).isEqualTo("Nice cafe");
        assertThat(jdbc.queryForObject("select content from posts where id=?", String.class, publicShareId)).isEqualTo("Public share");

        // Verify real SQL PostRepository.isInteractionClosed and PostService.commentAccess/commentReadAccess/sharePost.
        try (var factory = new org.hibernate.cfg.Configuration()
                .addAnnotatedClass(com.socialapp.post.entity.Post.class)
                .setPhysicalNamingStrategy(new org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", System.getenv("POST_TEST_POSTGRES_URL"))
                .setProperty("hibernate.connection.username", System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres"))
                .setProperty("hibernate.connection.password", System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", ""))
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .buildSessionFactory(); var session = factory.openSession()) {
            var repository = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(session)
                    .getRepository(com.socialapp.post.repository.PostRepository.class);
            var legacy = new PostService(repository, null, null, null);
            org.springframework.test.util.ReflectionTestUtils.setField(legacy, "typedRelationships", relationships);

            assertThat(repository.isInteractionClosed(friendsReviewId)).isTrue();
            var authorReadAccess = legacy.commentReadAccess(friendsReviewId, "actor");
            assertThat(authorReadAccess.exists()).isTrue();
            assertThat(authorReadAccess.accessible()).isTrue();
            assertThat(authorReadAccess.ownerId()).isNull();

            var authorAccess = legacy.commentAccess(friendsReviewId, "actor");
            assertThat(authorAccess.exists()).isTrue();
            assertThat(authorAccess.accessible()).isFalse();
            assertThat(authorAccess.denialCode()).isEqualTo(com.socialapp.common.dto.ContentAccessResponse.DENIAL_PLACE_CLOSED);
            assertCode(() -> legacy.sharePost(publicShareId, new com.socialapp.post.dto.ShareRequest("repost", com.socialapp.common.enums.Privacy.PUBLIC)), "PLACE_CLOSED");

            // Reposting or commenting on an intermediate or multi-hop share whose ancestor points to the closed Place is blocked via single CTE.
            jdbc.update("insert into posts(id,author_id,content,privacy,shared_post_id,created_at,updated_at) "
                    + "values ('intermediate-repost','sharer-1','Repost before close','PUBLIC',?,current_timestamp,current_timestamp)", publicShareId);
            jdbc.update("insert into posts(id,author_id,content,privacy,shared_post_id,created_at,updated_at) "
                    + "values ('multi-hop-repost','sharer-2','Hop 2 before close','PUBLIC','intermediate-repost',current_timestamp,current_timestamp)");
            assertThat(repository.isInteractionClosed("intermediate-repost")).isTrue();
            assertThat(repository.isInteractionClosed("multi-hop-repost")).isTrue();

            CurrentUserContext.setForTests("sharer-2", List.of("USER"));
            when(relationships.get("sharer-1", "sharer-2")).thenReturn(new PostRelationshipClient.Relationship(false, false));
            assertThat(legacy.commentAccess("intermediate-repost", "sharer-2").denialCode())
                    .isEqualTo(com.socialapp.common.dto.ContentAccessResponse.DENIAL_PLACE_CLOSED);
            assertCode(() -> legacy.sharePost("intermediate-repost",
                    new com.socialapp.post.dto.ShareRequest("repost of repost", com.socialapp.common.enums.Privacy.PUBLIC)), "PLACE_CLOSED");
            CurrentUserContext.setForTests("actor", List.of("USER"));

            // Cyclic shared_post_id rows and deep chains (> 32 hops) must terminate safely in PostgreSQL CTE.
            jdbc.update("insert into posts(id,author_id,content,privacy,shared_post_id,created_at,updated_at) "
                    + "values ('cycle-a','sharer-1','Cycle A','PUBLIC','cycle-b',current_timestamp,current_timestamp),"
                    + "       ('cycle-b','sharer-2','Cycle B','PUBLIC','cycle-a',current_timestamp,current_timestamp)");
            assertThat(repository.isInteractionClosed("cycle-a")).isFalse();

            String prev = publicShareId;
            for (int hop = 1; hop <= 34; hop++) {
                String next = "deep-hop-" + hop;
                jdbc.update("insert into posts(id,author_id,content,privacy,shared_post_id,created_at,updated_at) "
                        + "values (?,'sharer-1','Deep hop','PUBLIC',?,current_timestamp,current_timestamp)", next, prev);
                prev = next;
            }
            assertThat(repository.isInteractionClosed("deep-hop-32")).isTrue();
            assertThat(repository.isInteractionClosed("deep-hop-34")).isFalse();

            jdbc.update("update places set business_status='RELOCATED' where id='place'");
            assertThat(repository.isInteractionClosed(friendsReviewId)).isTrue();
            jdbc.update("update places set business_status='TEMPORARILY_CLOSED' where id='place'");
            assertThat(repository.isInteractionClosed(friendsReviewId)).isFalse();
            jdbc.update("update places set business_status='ACTIVE', record_status='MERGED' where id='place'");
            assertThat(repository.isInteractionClosed(friendsReviewId)).isTrue();
            jdbc.update("update places set record_status='ARCHIVED' where id='place'");
            assertThat(repository.isInteractionClosed(friendsReviewId)).isTrue();
            jdbc.update("update places set record_status='ACTIVE' where id='place'");
            assertThat(repository.isInteractionClosed(friendsReviewId)).isFalse();
        }
    }

    @Test
    void reviewUpdatePreservesTemporarilyClosedRelocatedAndMergedBehavior() throws Exception {
        String id = service.create(body("REVIEW", false), "create-status-edit").path("postId").asText();
        var patch = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Should be rejected\"}");

        jdbc.update("update places set business_status='TEMPORARILY_CLOSED' where id='place'");
        assertCode(() -> service.updateReview(id, patch, "edit-temp"), "PLACE_CLOSED");

        jdbc.update("update places set business_status='RELOCATED' where id='place'");
        assertCode(() -> service.updateReview(id, patch, "edit-relocated"), "PLACE_CLOSED");

        jdbc.update("update places set business_status='ACTIVE', record_status='MERGED' where id='place'");
        assertCode(() -> service.updateReview(id, patch, "edit-merged"), "PLACE_NOT_FOUND");

        assertThat(count("review_revision_history")).isZero();
        assertThat(jdbc.queryForObject("select edit_count from review_data where post_id=?", Integer.class, id)).isZero();
    }

    private long count(String table) { return jdbc.queryForObject("select count(*) from " + table, Long.class); }

    private void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, String code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(PostPayloadFailure.class,
                failure -> assertThat(failure.code()).isEqualTo(code));
    }
}
