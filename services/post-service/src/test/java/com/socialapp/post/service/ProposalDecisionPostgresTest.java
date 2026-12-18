package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.controller.ProposalDecisionController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.proposal.ProposalMediaClient;
import com.socialapp.post.proposal.ProposalRequest;
import com.socialapp.post.proposal.ProposalService;
import com.socialapp.post.proposal.ProposalView;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.ProposalDecisionRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class ProposalDecisionPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final Instant now = Instant.parse("2026-11-21T12:00:00Z");
    private JdbcTemplate jdbc;
    private JdbcTemplate admin;
    private String schema;
    private ProposalDecisionService service;
    private ProposalPostProcessor processor;
    private PlaceLinkedPostRepository posts;
    private TransactionTemplate tx;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "proposal_decision_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();
        var ds = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(ds);
        var transactions = new DataSourceTransactionManager(ds);
        tx = new TransactionTemplate(transactions);
        posts = new PlaceLinkedPostRepository(jdbc, schema);
        var proposals = new ProposalDecisionRepository(jdbc, schema);
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        service = new ProposalDecisionService(proposals, posts, accounts, mapper, transactions, clock);
        processor = new ProposalPostProcessor(proposals, posts, mapper, transactions, clock);
        mvc = MockMvcBuilders.standaloneSetup(new ProposalDecisionController(service))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new com.socialapp.common.exception.GlobalExceptionHandler()).build();
        jdbc.update("insert into place_proposals(id,proposer_id,name,primary_category_id,address,latitude,longitude) values ('proposal','author','Cafe','cafe','Address',10,106)");
        jdbc.update("insert into proposal_images values ('proposal','image')");
        jdbc.update("insert into place_proposal_secondary_categories values ('proposal','fashion-store')");
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE", List.of("ADMIN"))));
        CurrentUserContext.setForTests("admin", List.of("ADMIN"));
    }

    @AfterEach
    void cleanup() {
        CurrentUserContext.clearForTests();
        if (schema != null) admin.execute("drop schema " + schema + " cascade");
    }

    private JsonNode approve() throws Exception { return mapper.readTree("{\"decision\":\"APPROVE\"}"); }
    private JsonNode reject() throws Exception { return mapper.readTree("{\"decision\":\"REJECT\",\"reason\":\"Unable to verify\"}"); }
    private String decide() throws Exception { return service.decide("proposal", approve(), "approve").path("placeId").asText(); }
    private long count(String table) { return jdbc.queryForObject("select count(*) from " + table, Long.class); }
    private long events(String type) { return jdbc.queryForObject("select count(*) from post_outbox where event_type=?", Long.class, type); }
    private String state(String id) { return jdbc.queryForObject("select publish_status from posts where id=?", String.class, id); }
    private void pending(String id, String type, String privacy, Instant createdAt) {
        jdbc.update("insert into posts(id,author_id,privacy,post_type,place_proposal_id,publish_status,edit_count,version,created_at,updated_at) "
                + "values (?,'author',?,?,'proposal','PENDING_PLACE',?,1,?,?)", id, privacy, type, "SHARE".equals(type) ? 0 : null,
                Timestamp.from(createdAt), Timestamp.from(createdAt));
        if ("REVIEW".equals(type)) jdbc.update("insert into review_data(post_id,author_score) values (?,5)", id);
    }
    private void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, String code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(PostPayloadFailure.class, failure -> assertThat(failure.code()).isEqualTo(code));
    }

    @Test
    void pendingRemainsHiddenUntilSeparateProcessingCommitThenPublishesOnceWithPrivacy() throws Exception {
        pending("share", "SHARE", "FRIENDS", now.minusSeconds(10));
        pending("review", "REVIEW", "PUBLIC", now.minusSeconds(5));
        assertThat(count("places")).isZero();
        assertThat(count("post_outbox")).isZero();
        var request = approve();
        var first = service.decide("proposal", request, "approve");
        assertThat(first.path("status").asText()).isEqualTo("APPROVED");
        assertThat(first.path("imageIds").get(0).asText()).isEqualTo("image");
        assertThat(state("share")).isEqualTo("PENDING_PLACE");
        assertThat(count("proposal_post_jobs")).isEqualTo(1);
        assertThat(service.decide("proposal", request, "approve")).isEqualTo(first);
        assertThat(service.decide("proposal", request, "another-key")).isEqualTo(first);
        processor.drain();
        processor.drain();
        assertThat(count("places")).isEqualTo(1);
        assertThat(count("place_secondary_categories")).isEqualTo(1);
        assertThat(state("share")).isEqualTo("PUBLISHED");
        assertThat(state("review")).isEqualTo("PUBLISHED");
        assertThat(count("review_creation_ledger")).isEqualTo(1);
        assertThat(events("POST_CREATED")).isEqualTo(2);
        // One notification per real outcome: the decision once despite two replays, one per published Post.
        assertThat(events("PROPOSAL_DECIDED")).isEqualTo(1);
        assertThat(events("PENDING_POST_PUBLISHED")).isEqualTo(2);
        assertThat(count("post_outbox")).isEqualTo(5);
        var decided = mapper.readTree(jdbc.queryForObject("select payload::text from post_outbox where event_type='PROPOSAL_DECIDED'", String.class));
        assertThat(decided.path("recipientId").asText()).isEqualTo("author");
        assertThat(decided.path("decision").asText()).isEqualTo("APPROVED");
        assertThat(decided.path("targetType").asText()).isEqualTo("PLACE");
        assertThat(decided.path("targetId").asText()).isEqualTo(first.path("placeId").asText());
        var published = mapper.readTree(jdbc.queryForObject("select payload::text from post_outbox where event_type='PENDING_POST_PUBLISHED' and aggregate_id='share'", String.class));
        assertThat(published.path("recipientId").asText()).isEqualTo("author");
        assertThat(published.path("targetType").asText()).isEqualTo("POST");
        assertThat(published.path("targetId").asText()).isEqualTo("share");
        assertThat(published.path("eventId").asText()).isEqualTo(jdbc.queryForObject(
                "select event_id::text from post_outbox where event_type='PENDING_POST_PUBLISHED' and aggregate_id='share'", String.class));
        assertThat(jdbc.queryForObject("select privacy from posts where id='share'", String.class)).isEqualTo("FRIENDS");
        assertThat(jdbc.queryForObject("select created_at from review_creation_ledger", Timestamp.class).toInstant()).isEqualTo(now);
        assertThat(jdbc.queryForObject("select published_at from posts where id='review'", Timestamp.class).toInstant()).isEqualTo(now);
        assertThat(jdbc.queryForObject("select decided_by from place_proposals", String.class)).isEqualTo("admin");
        assertThat(jdbc.queryForObject("select count(*) from proposal_post_jobs where completed_at is not null", Long.class)).isEqualTo(1);
    }

    @Test
    void rejectDiscardsBothTypesAndWritesOneNotificationPerPostWithoutPublishing() throws Exception {
        pending("share", "SHARE", "PUBLIC", now);
        pending("review", "REVIEW", "FRIENDS", now);
        var request = reject();
        service.decide("proposal", request, "reject");
        processor.drain();
        service.decide("proposal", request, "retry");
        processor.drain();
        assertThat(state("share")).isEqualTo("DISCARDED");
        assertThat(state("review")).isEqualTo("DISCARDED");
        assertThat(count("places")).isZero();
        assertThat(count("review_creation_ledger")).isZero();
        assertThat(jdbc.queryForList("select event_type from post_outbox where event_type<>'PROPOSAL_DECIDED'", String.class)).containsOnly("POST_DISCARDED").hasSize(2);
        assertThat(events("PROPOSAL_DECIDED")).as("retry of the same rejection notifies once").isEqualTo(1);
        assertThat(events("PENDING_POST_PUBLISHED")).isZero();
        var decided = mapper.readTree(jdbc.queryForObject("select payload::text from post_outbox where event_type='PROPOSAL_DECIDED'", String.class));
        assertThat(decided.path("decision").asText()).isEqualTo("REJECTED");
        assertThat(decided.path("reason").asText()).isEqualTo("Unable to verify");
        assertThat(decided.path("targetType").asText()).isEqualTo("PROPOSAL");
        assertThat(decided.path("targetId").asText()).isEqualTo("proposal");
        var event = mapper.readTree(jdbc.queryForObject("select payload::text from post_outbox where aggregate_id='review'", String.class));
        assertThat(event.path("reasonCode").asText()).isEqualTo("PROPOSAL_REJECTED");
        assertThat(event.path("reason").asText()).isEqualTo("Unable to verify");
        assertThat(event.path("recipientId").asText()).isEqualTo("author");
        assertThat(event.path("version").asLong()).isEqualTo(2);
        var approval = approve();
        assertCode(() -> service.decide("proposal", approval, "opposite"), "PROPOSAL_ALREADY_DECIDED");
    }

    @Test
    void oppositeDecisionAndChangedPayloadReuseCannotMutateApprovedProposal() throws Exception {
        var approval = approve();
        var rejection = reject();
        service.decide("proposal", approval, "key");
        assertCode(() -> service.decide("proposal", rejection, "other"), "PROPOSAL_ALREADY_DECIDED");
        assertCode(() -> service.decide("proposal", rejection, "key"), "IDEMPOTENCY_KEY_REUSED");
        assertThat(count("places")).isEqualTo(1);
    }

    @Test
    void idempotencyIncludesResourceAndIsScopedToActor() throws Exception {
        var request = approve();
        service.decide("proposal", request, "key");
        assertCode(() -> service.decide("missing", request, "key"), "IDEMPOTENCY_KEY_REUSED");
        CurrentUserContext.setForTests("other-admin", List.of("ADMIN"));
        service.decide("proposal", request, "key");
        assertThat(count("places")).isEqualTo(1);
        assertThat(count("post_idempotency")).isEqualTo(2);
    }

    @Test
    void canonicalReplayAcceptsDifferentJsonFieldOrder() throws Exception {
        var a = mapper.readTree("{\"decision\":\"APPROVE\",\"location\":{\"address\":\"A\",\"latitude\":10,\"longitude\":106}}");
        var b = mapper.readTree("{\"location\":{\"longitude\":106,\"latitude\":10,\"address\":\"A\"},\"decision\":\"APPROVE\"}");
        assertThat(service.decide("proposal", a, "key")).isEqualTo(service.decide("proposal", b, "key"));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1})
    void cooldownUsesPublicationTimeAtThirtyDayBoundary(long offsetSeconds) throws Exception {
        pending("pending", "REVIEW", "PUBLIC", now.minusSeconds(100));
        String place = decide();
        Instant priorPublication = now.minusSeconds(30L * 86400 + offsetSeconds);
        jdbc.update("insert into review_creation_ledger(author_id,place_id,review_post_id,created_at) values ('author',?,'deleted-earlier',?)", place, Timestamp.from(priorPublication));
        processor.drain();
        assertThat(state("pending")).isEqualTo(offsetSeconds < 0 ? "DISCARDED" : "PUBLISHED");
        if (offsetSeconds < 0) {
            var event = mapper.readTree(jdbc.queryForObject("select payload::text from post_outbox where event_type='POST_DISCARDED'", String.class));
            assertThat(event.path("reasonCode").asText()).isEqualTo("REVIEW_COOLDOWN");
            assertThat(event.path("retryAt").asText()).isEqualTo(now.plusSeconds(1).toString());
            assertThat(count("review_creation_ledger")).isEqualTo(1);
            processor.drain();
            assertThat(state("pending")).isEqualTo("DISCARDED");
        }
    }

    @Test
    void equalCreationTimesUseIdOrderAndOnlyFirstReviewPublishes() throws Exception {
        pending("b", "REVIEW", "PUBLIC", now.minusSeconds(10));
        pending("a", "REVIEW", "FRIENDS", now.minusSeconds(10));
        decide();
        processor.drain();
        assertThat(state("a")).isEqualTo("PUBLISHED");
        assertThat(state("b")).isEqualTo("DISCARDED");
        assertThat(count("review_creation_ledger")).isEqualTo(1);
    }

    @Test
    void decisionRollbackDoesNotLeavePlaceOrJobOrIdempotencyRecord() throws Exception {
        jdbc.execute("alter table proposal_post_jobs add constraint reject_job check (false)");
        var request = approve();
        assertThatThrownBy(() -> service.decide("proposal", request, "key")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(count("places")).isZero();
        assertThat(count("post_idempotency")).isZero();
        assertThat(jdbc.queryForObject("select status from place_proposals", String.class)).isEqualTo("PENDING");
    }

    @Test
    void workerFailureRollsBackOnePostAndCanResumeAfterRestart() throws Exception {
        pending("a", "REVIEW", "PUBLIC", now);
        pending("b", "SHARE", "PUBLIC", now);
        decide();
        // Rejects every event the worker writes (the committed decision event is already stored).
        jdbc.execute("alter table post_outbox add constraint reject_event check (event_type = 'PROPOSAL_DECIDED')");
        assertThatThrownBy(processor::processNext).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(state("a")).isEqualTo("PENDING_PLACE");
        assertThat(count("review_creation_ledger")).isZero();
        assertThat(count("places")).isEqualTo(1);
        jdbc.execute("alter table post_outbox drop constraint reject_event");
        processor.drain();
        assertThat(state("a")).isEqualTo("PUBLISHED");
        assertThat(state("b")).isEqualTo("PUBLISHED");
        assertThat(events("POST_CREATED")).isEqualTo(2);
        assertThat(events("PENDING_POST_PUBLISHED")).as("the rolled-back attempt notified nobody").isEqualTo(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void discardedOutboxRetriesBrokerFailureAndDispatchesTypedNotificationEvent() throws Exception {
        pending("pending", "SHARE", "PUBLIC", now);
        service.decide("proposal", reject(), "reject");
        processor.drain();
        org.springframework.kafka.core.KafkaTemplate<String,Object> kafka = mock(org.springframework.kafka.core.KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), any())).thenReturn(java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("Broker unavailable")));
        var publisher = new PostOutboxPublisher(jdbc, kafka, mapper, schema);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            try { publisher.publish(); }
            catch (Exception failure) { throw new IllegalStateException(failure); }
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from post_outbox where published_at is null", Long.class)).isEqualTo(2);
        when(kafka.send(anyString(), anyString(), any())).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(null));
        tx.executeWithoutResult(s -> {
            try { publisher.publish(); }
            catch (Exception failure) { throw new IllegalStateException(failure); }
        });
        var event = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(kafka).send(eq(com.socialapp.common.event.KafkaTopics.POST_DISCARDED), eq("pending"), event.capture());
        assertThat(event.getValue()).isInstanceOfSatisfying(com.socialapp.common.event.PostDiscardedEvent.class,
                discarded -> assertThat(discarded.recipientId()).isEqualTo("author"));
        // The older decision event is first in line: it failed once on the broker and was retried.
        var decision = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(kafka, times(2)).send(eq(com.socialapp.common.event.KafkaTopics.PLACE_MODERATION), eq("proposal"), decision.capture());
        assertThat(decision.getValue()).isInstanceOfSatisfying(com.socialapp.common.event.PlaceModerationEvent.class, moderation -> {
            assertThat(moderation.eventType()).isEqualTo("PROPOSAL_DECIDED");
            assertThat(moderation.recipientId()).isEqualTo("author");
            assertThat(moderation.decision()).isEqualTo("REJECTED");
        });
        assertThat(jdbc.queryForObject("select count(*) from post_outbox where published_at is null", Long.class)).isZero();
    }

    @Test
    void concurrentApprovalCreatesExactlyOnePlace() throws Exception {
        var request = approve();
        race(() -> { service.decide("proposal", request, "first"); return 1; },
                () -> { service.decide("proposal", request, "second"); return 1; });
        assertThat(count("places")).isEqualTo(1);
        assertThat(count("proposal_post_jobs")).isEqualTo(1);
    }

    @Test
    void concurrentOppositeDecisionsLeaveOnlyOneFinalOutcome() throws Exception {
        var approval = approve();
        var rejection = reject();
        java.util.function.Function<JsonNode, Callable<Integer>> attempt = body -> () -> {
            try { service.decide("proposal", body, body.get("decision").asText()); }
            catch (PostPayloadFailure failure) { assertThat(failure.code()).isEqualTo("PROPOSAL_ALREADY_DECIDED"); }
            return 1;
        };
        race(attempt.apply(approval), attempt.apply(rejection));
        assertThat(count("proposal_post_jobs")).isEqualTo(1);
        assertThat(count("post_idempotency")).isEqualTo(1);
        String status = jdbc.queryForObject("select status from place_proposals", String.class);
        assertThat(count("places")).isEqualTo("APPROVED".equals(status) ? 1 : 0);
    }

    @Test
    void concurrentCreationAndDecisionCannotStrandAPendingPost() throws Exception {
        var approval = approve();
        var request = mapper.readTree("{\"postType\":\"SHARE\",\"visibility\":\"PUBLIC\",\"placeProposalId\":\"proposal\",\"content\":\"Hi\"}");
        var target = new PlaceLinkedPostService(posts, mock(com.socialapp.post.client.PostMediaClient.class), accounts,
                mock(com.socialapp.post.client.PostRelationshipClient.class), mapper, Clock.fixed(now, ZoneOffset.UTC), tx);
        race(() -> { service.decide("proposal", approval, "approve"); return 1; }, () -> {
            CurrentUserContext.setForTests("author", List.of("USER"));
            try { tx.execute(s -> target.create(request, "create")); }
            catch (PostPayloadFailure failure) { assertThat(failure.code()).isEqualTo("PROPOSAL_ALREADY_DECIDED"); }
            return 1;
        });
        processor.drain();
        assertThat(jdbc.queryForObject("select count(*) from posts where publish_status='PENDING_PLACE'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from posts where publish_status='PUBLISHED'", Long.class)).isEqualTo(count("posts"));
    }

    @Test
    void concurrentDirectReviewAndPendingPublicationShareCooldownLock() throws Exception {
        pending("pending", "REVIEW", "PUBLIC", now);
        String place = decide();
        var request = mapper.readTree("{\"postType\":\"REVIEW\",\"visibility\":\"PUBLIC\",\"content\":\"Cafe review\",\"placeId\":\"" + place + "\",\"review\":{\"authorScore\":5}}");
        var target = new PlaceLinkedPostService(posts, mock(com.socialapp.post.client.PostMediaClient.class), accounts,
                mock(com.socialapp.post.client.PostRelationshipClient.class), mapper, Clock.fixed(now, ZoneOffset.UTC), tx);
        race(() -> { processor.drain(); return 1; }, () -> {
            CurrentUserContext.setForTests("author", List.of("USER"));
            try { tx.execute(s -> target.create(request, "direct")); }
            catch (PostPayloadFailure failure) { assertThat(failure.code()).isEqualTo("REVIEW_COOLDOWN"); }
            return 1;
        });
        processor.drain();
        assertThat(jdbc.queryForObject("select count(*) from posts where publish_status='PUBLISHED'", Long.class)).isEqualTo(1);
        assertThat(count("review_creation_ledger")).isEqualTo(1);
    }

    @Test
    void concurrentWorkersDoNotPublishSamePostOrSkipOlderReview() throws Exception {
        pending("a", "REVIEW", "PUBLIC", now);
        pending("b", "REVIEW", "PUBLIC", now);
        decide();
        race(() -> { processor.drain(); return 1; }, () -> { processor.drain(); return 1; });
        processor.drain();
        assertThat(state("a")).isEqualTo("PUBLISHED");
        assertThat(state("b")).isEqualTo("DISCARDED");
        assertThat(events("POST_CREATED")).isEqualTo(1);
        assertThat(events("POST_DISCARDED")).isEqualTo(1);
        assertThat(events("PENDING_POST_PUBLISHED")).isEqualTo(1);
    }

    @Test
    void creationAfterDecisionIsRejectedInsteadOfLeavingUnprocessedPost() throws Exception {
        decide();
        var media = mock(com.socialapp.post.client.PostMediaClient.class);
        var target = new PlaceLinkedPostService(posts, media, accounts, mock(com.socialapp.post.client.PostRelationshipClient.class),
                mapper, Clock.fixed(now, ZoneOffset.UTC), tx);
        CurrentUserContext.setForTests("author", List.of("USER"));
        var request = mapper.readTree("{\"postType\":\"SHARE\",\"visibility\":\"PUBLIC\",\"placeProposalId\":\"proposal\",\"content\":\"Hi\"}");
        assertCode(() -> tx.execute(s -> target.create(request, "late")), "PROPOSAL_ALREADY_DECIDED");
        assertThat(count("posts")).isZero();
    }

    @Test
    void adminHttpAuthorizationAndAccountRevocationAreEnforced() throws Exception {
        CurrentUserContext.clearForTests();
        mvc.perform(post("/api/place-proposals/proposal/decision").header("Idempotency-Key", "key").contentType("application/json").content(approve().toString()))
                .andExpect(status().isUnauthorized());
        CurrentUserContext.setForTests("author", List.of("USER"));
        mvc.perform(post("/api/place-proposals/proposal/decision").header("Idempotency-Key", "key").contentType("application/json").content(approve().toString()))
                .andExpect(status().isForbidden());
        CurrentUserContext.setForTests("admin", List.of("ADMIN"));
        when(accounts.get("admin")).thenReturn(ApiResponse.success(new PostAccountClient.Account("admin", "ACTIVE", List.of("USER"))));
        var request = approve();
        assertCode(() -> service.decide("proposal", request, "revoked"), "PERMISSION_DENIED");
        when(accounts.get("admin")).thenReturn(ApiResponse.success(new PostAccountClient.Account("admin", "BANNED", List.of("ADMIN"))));
        assertCode(() -> service.decide("proposal", request, "banned"), "PERMISSION_DENIED");
        assertThat(count("places")).isZero();
        assertThat(count("post_idempotency")).isZero();

        CurrentUserContext.setForTests("role-admin", List.of("ROLE_ADMIN"));
        when(accounts.get("role-admin")).thenReturn(ApiResponse.success(new PostAccountClient.Account("role-admin", "ACTIVE", List.of("ROLE_ADMIN"))));
        var missingLocation = approve();
        assertCode(() -> service.decide("missing-proposal", missingLocation, "role-admin-check"), "RESOURCE_NOT_FOUND");
    }

    @Test
    void confirmationRequiresCompleteLocationButAdminCanCorrectIt() throws Exception {
        jdbc.update("update place_proposals set latitude=null,longitude=null");
        var request = approve();
        assertCode(() -> service.decide("proposal", request, "missing-location"), "INVALID_LOCATION");
        mvc.perform(post("/api/place-proposals/proposal/decision").header("Idempotency-Key", "corrected")
                        .contentType("application/json").content("{\"decision\":\"APPROVE\",\"location\":{\"address\":\"Corrected\",\"latitude\":-90,\"longitude\":180}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.address").value("Corrected"))
                .andExpect(jsonPath("$.data.latitude").value(-90)).andExpect(header().string("Cache-Control", "no-store"));
        assertThat(jdbc.queryForObject("select address from places", String.class)).isEqualTo("Corrected");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "[]", "{\"decision\":\"OTHER\"}", "{\"decision\":\"REJECT\",\"reason\":\" \"}",
            "{\"decision\":\"APPROVE\",\"placeId\":\"injected\"}",
            "{\"decision\":\"APPROVE\",\"location\":{\"address\":\"A\",\"latitude\":91,\"longitude\":0}}",
            "{\"decision\":\"APPROVE\",\"location\":{\"address\":\"A\",\"latitude\":0,\"longitude\":181}}",
            "{\"decision\":\"APPROVE\",\"location\":{\"address\":\"A\",\"latitude\":0}}"})
    void invalidPayloadsDoNotChangeProposal(String payload) throws Exception {
        mvc.perform(post("/api/place-proposals/proposal/decision").header("Idempotency-Key", "invalid")
                        .contentType("application/json").content(payload)).andExpect(status().is4xxClientError());
        assertThat(count("places")).isZero();
        assertThat(count("proposal_post_jobs")).isZero();
    }

    @Test
    void missingKeyAndMissingProposalFailWithoutSideEffects() throws Exception {
        var request = approve();
        assertCode(() -> service.decide("proposal", request, null), "BAD_REQUEST");
        assertCode(() -> service.decide("missing", request, "key"), "RESOURCE_NOT_FOUND");
        assertThat(count("places")).isZero();
    }

    @Test
    void endToEndIntegration_proposalFromTicket22_linkedPostFromTicket26_decidedAndPublishedByTicket25() throws Exception {
        // 1. Create Proposal via Ticket 22 ProposalService
        ProposalMediaClient propMedia = mock(ProposalMediaClient.class);
        when(propMedia.get("img-prop")).thenReturn(ApiResponse.success(new ProposalMediaClient.Media("img-prop", "proposer-1", "image/png")));
        ProposalService propService = new ProposalService(jdbc, propMedia, mapper, tx.getTransactionManager());

        CurrentUserContext.setForTests("proposer-1", List.of("USER"));
        var propRequest = new ProposalRequest("Bistro Pho", "cafe", List.of("fashion-store"), List.of("img-prop"), "456 Le Loi", 10.77, 106.70);
        ProposalView createdProposal = propService.create(propRequest, "key-prop-1");
        assertThat(createdProposal).isNotNull();
        assertThat(createdProposal.id()).isNotBlank();
        assertThat(createdProposal.status()).isEqualTo("PENDING");
        String propId = createdProposal.id();

        // 2. Create Place-linked Post via Ticket 26 PlaceLinkedPostService
        PostMediaClient postMedia = mock(PostMediaClient.class);
        PostRelationshipClient relationships = mock(PostRelationshipClient.class);
        when(postMedia.get("img-post")).thenReturn(ApiResponse.success(new PostMediaClient.Media("img-post", "proposer-1", "/url/post.jpg", "image/jpeg")));
        when(accounts.get("proposer-1")).thenReturn(ApiResponse.success(new PostAccountClient.Account("proposer-1", "ACTIVE", List.of("USER"))));
        PlaceLinkedPostService placeLinkedPostService = new PlaceLinkedPostService(posts, postMedia, accounts, relationships,
                mapper, Clock.fixed(now, ZoneOffset.UTC), tx);

        var postPayload = mapper.readTree("{" +
                "\"postType\":\"SHARE\"," +
                "\"visibility\":\"PUBLIC\"," +
                "\"placeProposalId\":\"" + propId + "\"," +
                "\"content\":\"Great new bistro coming soon!\"," +
                "\"mediaIds\":[\"img-post\"]" +
                "}");
        JsonNode createdPost = placeLinkedPostService.create(postPayload, "key-post-1");
        assertThat(createdPost).isNotNull();
        String postId = createdPost.path("postId").asText();
        assertThat(postId).isNotBlank();
        assertThat(createdPost.path("publishStatus").asText()).isEqualTo("PENDING_PLACE");

        // Verify post is PENDING_PLACE and place does not exist yet
        assertThat(state(postId)).isEqualTo("PENDING_PLACE");
        assertThat(count("places")).isZero();

        // 3. Admin decides APPROVE via Ticket 25 ProposalDecisionService
        CurrentUserContext.setForTests("admin", List.of("ADMIN"));
        when(accounts.get("admin")).thenReturn(ApiResponse.success(new PostAccountClient.Account("admin", "ACTIVE", List.of("ADMIN"))));
        var decisionResult = service.decide(propId, approve(), "decide-prop-1");
        assertThat(decisionResult.path("status").asText()).isEqualTo("APPROVED");
        String placeId = decisionResult.path("placeId").asText();
        assertThat(placeId).isNotBlank();

        // Before processor drains, post is still PENDING_PLACE
        assertThat(state(postId)).isEqualTo("PENDING_PLACE");

        // 4. Background processor drains jobs
        processor.drain();

        // Verify Place was created and Post was PUBLISHED
        assertThat(count("places")).isEqualTo(1);
        assertThat(state(postId)).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("select place_id from posts where id=?", String.class, postId)).isEqualTo(placeId);
        assertThat(jdbc.queryForObject("select place_proposal_id from posts where id=?", String.class, postId)).isNull();
        assertThat(events("POST_CREATED")).isEqualTo(1);
        assertThat(events("PROPOSAL_DECIDED")).isEqualTo(1);
        assertThat(jdbc.queryForObject("select payload->>'recipientId' from post_outbox where event_type='PENDING_POST_PUBLISHED'", String.class))
                .isEqualTo("proposer-1");
    }

    @Test
    void endToEndIntegration_proposalFromTicket22_linkedPostFromTicket26_rejectedAndDiscardedByTicket25() throws Exception {
        // 1. Create Proposal via Ticket 22 ProposalService
        ProposalMediaClient propMedia = mock(ProposalMediaClient.class);
        when(propMedia.get("img-prop")).thenReturn(ApiResponse.success(new ProposalMediaClient.Media("img-prop", "proposer-1", "image/png")));
        ProposalService propService = new ProposalService(jdbc, propMedia, mapper, tx.getTransactionManager());

        CurrentUserContext.setForTests("proposer-1", List.of("USER"));
        var propRequest = new ProposalRequest("Fake Place", "cafe", List.of(), List.of("img-prop"), "Unknown St", 10.0, 106.0);
        ProposalView createdProposal = propService.create(propRequest, "key-prop-rej");
        String propId = createdProposal.id();

        // 2. Create Post via Ticket 26 PlaceLinkedPostService
        PostMediaClient postMedia = mock(PostMediaClient.class);
        PostRelationshipClient relationships = mock(PostRelationshipClient.class);
        when(postMedia.get("img-post")).thenReturn(ApiResponse.success(new PostMediaClient.Media("img-post", "proposer-1", "/url/p.jpg", "image/jpeg")));
        when(accounts.get("proposer-1")).thenReturn(ApiResponse.success(new PostAccountClient.Account("proposer-1", "ACTIVE", List.of("USER"))));
        PlaceLinkedPostService placeLinkedPostService = new PlaceLinkedPostService(posts, postMedia, accounts, relationships,
                mapper, Clock.fixed(now, ZoneOffset.UTC), tx);

        var postPayload = mapper.readTree("{" +
                "\"postType\":\"SHARE\"," +
                "\"visibility\":\"PUBLIC\"," +
                "\"placeProposalId\":\"" + propId + "\"," +
                "\"content\":\"Pending post to be rejected\"," +
                "\"mediaIds\":[\"img-post\"]" +
                "}");
        JsonNode createdPost = placeLinkedPostService.create(postPayload, "key-post-rej");
        String postId = createdPost.path("postId").asText();
        assertThat(state(postId)).isEqualTo("PENDING_PLACE");

        // 3. Admin decides REJECT via Ticket 25 ProposalDecisionService
        CurrentUserContext.setForTests("admin", List.of("ADMIN"));
        when(accounts.get("admin")).thenReturn(ApiResponse.success(new PostAccountClient.Account("admin", "ACTIVE", List.of("ADMIN"))));
        var decisionResult = service.decide(propId, reject(), "decide-prop-rej");
        assertThat(decisionResult.path("status").asText()).isEqualTo("REJECTED");
        assertThat(decisionResult.path("rejectionReason").asText()).isEqualTo("Unable to verify");

        // 4. Background processor drains jobs
        processor.drain();

        // Verify Post is DISCARDED, no Place created, outbox contains POST_DISCARDED
        assertThat(count("places")).isZero();
        assertThat(state(postId)).isEqualTo("DISCARDED");
        assertThat(jdbc.queryForObject("select discard_reason from posts where id=?", String.class, postId)).isEqualTo("Unable to verify");
        assertThat(events("POST_DISCARDED")).isEqualTo(1);
        assertThat(events("PENDING_POST_PUBLISHED")).isZero();
        assertThat(jdbc.queryForObject("select payload->>'recipientId' from post_outbox where event_type='PROPOSAL_DECIDED'", String.class))
                .isEqualTo("proposer-1");
    }

    @Test
    void approvalCopiesFirstProposalImageUrlToPlaceAndExposesCoverImageUrl() throws Exception {
        ProposalMediaClient propMedia = mock(ProposalMediaClient.class);
        String firstCoverUrl = "/api/media/z-cover/content/media.png";
        String secondUrl = "/api/media/a-extra/content/media.jpg";
        when(propMedia.get("z-cover")).thenReturn(ApiResponse.success(
                new ProposalMediaClient.Media("z-cover", "proposer-1", "image/png", firstCoverUrl)));
        when(propMedia.get("a-extra")).thenReturn(ApiResponse.success(
                new ProposalMediaClient.Media("a-extra", "proposer-1", "image/jpeg", secondUrl)));
        ProposalService propService = new ProposalService(jdbc, propMedia, mapper, tx.getTransactionManager());

        CurrentUserContext.setForTests("proposer-1", List.of("USER"));
        ProposalView created = propService.create(
                new ProposalRequest("Roastery Cover", "cafe", List.of(), List.of("z-cover", "a-extra"), "12 Nguyễn Huệ", 10.77, 106.70),
                "cover-proposal-key");

        CurrentUserContext.setForTests("admin", List.of("ADMIN"));
        when(accounts.get("admin")).thenReturn(ApiResponse.success(
                new PostAccountClient.Account("admin", "ACTIVE", List.of("ADMIN"))));
        String placeId = service.decide(created.id(), approve(), "cover-approve-key").path("placeId").asText();

        var placeRead = new com.socialapp.post.repository.PlaceReadRepository(jdbc, schema);
        var loaded = placeRead.findVisibleById(placeId).orElseThrow();
        assertThat(loaded.coverImageUrl()).isEqualTo(firstCoverUrl);
        var listed = placeRead.searchVisible(List.of("Roastery"), null, org.springframework.data.domain.PageRequest.of(0, 10));
        assertThat(listed.getContent()).singleElement().satisfies(p -> assertThat(p.coverImageUrl()).isEqualTo(firstCoverUrl));

        // Legacy proposal without cover_image_url still approves cleanly with null coverImageUrl.
        String legacyPlaceId = decide();
        assertThat(placeRead.findVisibleById(legacyPlaceId).orElseThrow().coverImageUrl()).isNull();
    }

    @Test
    void approvePersistsOptionalAreaIdAndPriceLevelAndRejectsUnknownArea_235() throws Exception {
        var unknownArea = mapper.readTree("{\"decision\":\"APPROVE\",\"areaId\":\"no-such-area\",\"priceLevel\":\"BUDGET\"}");
        assertCode(() -> service.decide("proposal", unknownArea, "bad-area-key"), "INVALID_PROPOSAL_PAYLOAD");
        assertThat(count("places")).isZero();

        var withMeta = mapper.readTree("{\"decision\":\"APPROVE\",\"areaId\":\"hcm-quan-1\",\"priceLevel\":\"MODERATE\"}");
        String placeId = service.decide("proposal", withMeta, "meta-approve-key").path("placeId").asText();

        var placeRead = new com.socialapp.post.repository.PlaceReadRepository(jdbc, schema);
        var loaded = placeRead.findVisibleById(placeId).orElseThrow();
        assertThat(loaded.priceLevel()).isEqualTo("MODERATE");
        assertThat(loaded.area()).isNotNull();
        assertThat(loaded.area().id()).isEqualTo("hcm-quan-1");
        var filtered = placeRead.searchVisible(List.of(), null, null, List.of(), null,
                List.of("MODERATE"), List.of("hcm-quan-1"), org.springframework.data.domain.PageRequest.of(0, 10));
        assertThat(filtered.getContent()).extracting(com.socialapp.post.dto.PlaceResponse::id).containsExactly(placeId);
    }

    private void race(Callable<Integer> first, Callable<Integer> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        try {
            java.util.function.Function<Callable<Integer>, Callable<Integer>> start = task -> () -> {
                CurrentUserContext.setForTests("admin", List.of("ADMIN"));
                try {
                    ready.countDown();
                    if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Race did not start");
                    return task.call();
                } finally { CurrentUserContext.clearForTests(); }
            };
            var a = executor.submit(start.apply(first));
            var b = executor.submit(start.apply(second));
            assertThat(a.get(20, TimeUnit.SECONDS) + b.get(20, TimeUnit.SECONDS)).isEqualTo(2);
        } finally { executor.shutdownNow(); }
    }
}
