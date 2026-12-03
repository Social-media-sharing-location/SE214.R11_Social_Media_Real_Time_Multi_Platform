package com.socialapp.moderation.service;

import com.socialapp.common.event.AdminAuditEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.moderation.config.ReportsTargetTypeConstraintSynchronizer;
import com.socialapp.moderation.dto.ResolveReportRequest;
import com.socialapp.moderation.entity.AdminAuditLog;
import com.socialapp.moderation.entity.Report;
import com.socialapp.moderation.entity.ReportReason;
import com.socialapp.moderation.entity.ReportStatus;
import com.socialapp.moderation.entity.ReportTargetType;
import com.socialapp.moderation.repository.AdminAuditLogRepository;
import com.socialapp.moderation.repository.ReportRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Real PostgreSQL integration tests for AdminAuditLog DDL/indexes, search queries with
 * nullable filters, long targetId/detail truncation, and concurrent ReportRepository.resolveIfPending.
 */
@DataJpaTest(properties = {
        "spring.config.import=",
        "spring.jpa.hibernate.ddl-auto=update"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_POSTGRES_TESTS", matches = "true")
@Import({AdminAuditService.class, ModerationService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ModerationAuditPostgresTest {

    private static final String SCHEMA = "moderation_pg_" + UUID.randomUUID().toString().replace("-", "");
    private static final String JDBC_URL = System.getenv().getOrDefault(
            "MODERATION_TEST_POSTGRES_URL",
            "jdbc:postgresql://" + System.getenv().getOrDefault("DB_HOST", "127.0.0.1") + ":"
                    + System.getenv().getOrDefault("DB_PORT", "5432") + "/postgres");
    private static final String DB_USER = System.getenv().getOrDefault("DB_USER", "postgres");
    private static final String DB_PASS = System.getenv().getOrDefault("DB_PASSWORD", "socialapp-ci");

    @DynamicPropertySource
    static void configureSchema(DynamicPropertyRegistry registry) throws Exception {
        if ("true".equals(System.getenv("RUN_NATIVE_POSTGRES_TESTS"))) {
            try (var conn = DriverManager.getConnection(JDBC_URL, DB_USER, DB_PASS);
                 var stmt = conn.createStatement()) {
                stmt.execute("create schema if not exists " + SCHEMA);
            }
        }
        registry.add("spring.datasource.url", () -> JDBC_URL);
        registry.add("spring.datasource.username", () -> DB_USER);
        registry.add("spring.datasource.password", () -> DB_PASS);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
    }

    @AfterAll
    static void dropSchema() throws Exception {
        if ("true".equals(System.getenv("RUN_NATIVE_POSTGRES_TESTS"))) {
            try (var conn = DriverManager.getConnection(JDBC_URL, DB_USER, DB_PASS);
                 var stmt = conn.createStatement()) {
                stmt.execute("drop schema if exists " + SCHEMA + " cascade");
            }
        }
    }

    @Autowired
    private AdminAuditLogRepository auditLogRepository;

    @Autowired
    private ReportRepository reportRepository;

    @Autowired
    private AdminAuditService auditService;

    @Autowired
    private ModerationService moderationService;

    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private KafkaTemplate<String, Object> kafkaTemplate;

    @BeforeEach
    void cleanTables() {
        auditLogRepository.deleteAll();
        reportRepository.deleteAll();
        reset(kafkaTemplate);
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.completedFuture((SendResult<String, Object>) null));
        CurrentUserContext.clearForTests();
    }

    @Test
    void schemaIndexesAndNullableSearchFilters_workAgainstRealPostgres() {
        List<String> indexNames = jdbc.queryForList(
                "select indexname from pg_indexes where schemaname = ? and tablename = 'admin_audit_logs'",
                String.class, SCHEMA);
        assertThat(indexNames).contains(
                "idx_admin_audit_logs_occurred_at",
                "idx_admin_audit_logs_target",
                "idx_admin_audit_logs_actor");

        auditService.store(new AdminAuditEvent("evt-older", "admin-1", "ACCOUNT_BAN", "ACCOUNT", "acc-1",
                AdminAuditEvent.OUTCOME_SUCCESS, "spam", "REFRESH_TOKENS_REVOKED:1", "auth-service",
                Instant.parse("2026-11-27T01:00:00Z")));
        // Long detail (> 64 and > 255 chars) must be truncated cleanly and never dropped as a false duplicate.
        auditService.store(new AdminAuditEvent("evt-newer", "admin-2", "REPORT_REMOVE_CONTENT", "REPORT", "rep-1",
                AdminAuditEvent.OUTCOME_SUCCESS, "violation", "POST:" + "z".repeat(300), "moderation-service",
                Instant.parse("2026-11-27T02:00:00Z")));
        // Redelivery of existing eventId is idempotent on real Postgres too.
        auditService.store(new AdminAuditEvent("evt-newer", "admin-2", "REPORT_REMOVE_CONTENT", "REPORT", "rep-1",
                AdminAuditEvent.OUTCOME_SUCCESS, "violation", "POST:dup", "moderation-service",
                Instant.parse("2026-11-27T02:00:00Z")));

        var all = auditLogRepository.search(null, null, null, null, PageRequest.of(0, 20));
        assertThat(all.getContent()).extracting(AdminAuditLog::getId).containsExactly("evt-newer", "evt-older");
        assertThat(all.getContent().get(0).getDetail()).hasSize(AdminAuditService.MAX_DETAIL_LENGTH);

        var filtered = auditLogRepository.search("admin-1", "ACCOUNT", "acc-1", "ACCOUNT_BAN", PageRequest.of(0, 20));
        assertThat(filtered.getContent()).extracting(AdminAuditLog::getId).containsExactly("evt-older");
    }

    @Test
    void concurrentResolveReport_commitsExactlyOneWinnerAndPersistsFailedAuditForLoser() throws Exception {
        Report saved = reportRepository.saveAndFlush(Report.builder()
                .reporterId("reporter-1")
                .targetType(ReportTargetType.POST)
                .targetId("review-" + "x".repeat(120))
                .reason(ReportReason.SPAM)
                .status(ReportStatus.PENDING)
                .build());

        int threads = 2;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(threads);
        try {
            var futures = List.of(
                    pool.submit(() -> attemptResolve("admin-1", saved.getId(), ready, go, winners, conflicts)),
                    pool.submit(() -> attemptResolve("admin-2", saved.getId(), ready, go, winners, conflicts)));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (var f : futures) {
                f.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(winners.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);
        verify(kafkaTemplate, times(1)).send(eq(KafkaTopics.CONTENT_REMOVED), eq(saved.getTargetId()), any());

        var logs = auditLogRepository.search(null, "REPORT", saved.getId(), null, PageRequest.of(0, 10)).getContent();
        assertThat(logs).extracting(AdminAuditLog::getOutcome)
                .containsExactlyInAnyOrder(AdminAuditEvent.OUTCOME_SUCCESS, AdminAuditEvent.OUTCOME_FAILED);
    }

    @Test
    void constraintSynchronizer_expandsOutdatedReportsTargetTypeCheckForFanpagePromotion() {
        jdbc.execute("alter table \"" + SCHEMA + "\".reports drop constraint if exists reports_target_type_check");
        jdbc.execute("alter table \"" + SCHEMA + "\".reports add constraint reports_target_type_check "
                + "check (target_type in ('POST','COMMENT','REEL','STORY','USER','GROUP','FANPAGE'))");

        new ReportsTargetTypeConstraintSynchronizer(jdbc, SCHEMA).synchronize();

        Report saved = reportRepository.saveAndFlush(Report.builder()
                .reporterId("reporter-promo")
                .targetType(ReportTargetType.FANPAGE_PROMOTION)
                .targetId("promo-1")
                .reason(ReportReason.MISINFORMATION)
                .status(ReportStatus.PENDING)
                .build());
        assertThat(saved.getTargetType()).isEqualTo(ReportTargetType.FANPAGE_PROMOTION);
    }

    private Void attemptResolve(String adminId, String reportId, CountDownLatch ready, CountDownLatch go,
                                AtomicInteger winners, AtomicInteger conflicts) throws Exception {
        CurrentUserContext.setForTests(adminId, List.of("USER", "ADMIN"));
        try {
            ready.countDown();
            assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
            moderationService.resolveReport(reportId,
                    new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "spam review"));
            winners.incrementAndGet();
        } catch (ConflictException ex) {
            assertThat(ex.getCode()).isEqualTo(ModerationService.REPORT_ALREADY_RESOLVED);
            conflicts.incrementAndGet();
        } finally {
            CurrentUserContext.clearForTests();
        }
        return null;
    }
}
