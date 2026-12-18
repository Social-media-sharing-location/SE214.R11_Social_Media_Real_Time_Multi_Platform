package com.socialapp.moderation.service;

import com.socialapp.common.event.AdminAuditEvent;
import com.socialapp.common.event.ContentRemovedEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.moderation.dto.CreateReportRequest;
import com.socialapp.moderation.dto.ResolveReportRequest;
import com.socialapp.moderation.entity.Report;
import com.socialapp.moderation.entity.ReportReason;
import com.socialapp.moderation.entity.ReportStatus;
import com.socialapp.moderation.entity.ReportTargetType;
import com.socialapp.moderation.repository.ReportRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@SuppressWarnings("unchecked")
class ModerationServiceTest {

    @Mock
    private ReportRepository reportRepository;

    @Mock
    private AdminAuditService auditService;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private ModerationService moderationService;

    @BeforeEach
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        moderationService = new ModerationService(reportRepository, kafkaTemplate, auditService);
    }

    @AfterEach
    void clearContext() {
        CurrentUserContext.clearForTests();
    }

    private Report pendingReport(String id, String targetId, ReportTargetType targetType) {
        return Report.builder()
                .id(id)
                .reporterId("reporter-1")
                .targetType(targetType)
                .targetId(targetId)
                .reason(ReportReason.HARASSMENT)
                .status(ReportStatus.PENDING)
                .build();
    }

    @Test
    void createReport_authenticated_savesPendingReportWithoutPublishingRemoval() {
        CurrentUserContext.setForTests("reporter-1", List.of("USER"));
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));

        Report saved = moderationService.createReport(
                new CreateReportRequest(ReportTargetType.POST, "review-1", ReportReason.SPAM, "spam review"));

        assertThat(saved.getReporterId()).isEqualTo("reporter-1");
        assertThat(saved.getStatus()).isEqualTo(ReportStatus.PENDING);
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void createReport_unauthenticated_throwsUnauthorized() {
        assertThatThrownBy(() -> moderationService.createReport(
                new CreateReportRequest(ReportTargetType.POST, "post-1", ReportReason.SPAM, null)))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void getMyReports_returnsOnlyCurrentUserReports() {
        CurrentUserContext.setForTests("reporter-1", List.of("USER"));
        Pageable pageable = PageRequest.of(0, 20);
        Report r = pendingReport("r1", "post-1", ReportTargetType.POST);
        when(reportRepository.findByReporterIdOrderByCreatedAtDesc("reporter-1", pageable))
                .thenReturn(new PageImpl<>(List.of(r)));

        Page<Report> page = moderationService.getMyReports(pageable);

        assertThat(page.getContent()).containsExactly(r);
    }

    @Test
    void listReports_nonAdmin_throwsForbidden() {
        CurrentUserContext.setForTests("plain-user", List.of("USER"));

        assertThatThrownBy(() -> moderationService.listReports(null, null, PageRequest.of(0, 20)))
                .isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo("PERMISSION_DENIED");
    }

    @Test
    void listReports_admin_routesFilterCombinations() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Pageable pageable = PageRequest.of(0, 20);
        when(reportRepository.findByStatusAndTargetTypeOrderByCreatedAtDesc(ReportStatus.PENDING, ReportTargetType.POST, pageable))
                .thenReturn(Page.empty());
        when(reportRepository.findByStatusOrderByCreatedAtDesc(ReportStatus.PENDING, pageable))
                .thenReturn(Page.empty());
        when(reportRepository.findByTargetTypeOrderByCreatedAtDesc(ReportTargetType.COMMENT, pageable))
                .thenReturn(Page.empty());
        when(reportRepository.findAllByOrderByCreatedAtDesc(pageable))
                .thenReturn(Page.empty());

        moderationService.listReports(ReportStatus.PENDING, ReportTargetType.POST, pageable);
        moderationService.listReports(ReportStatus.PENDING, null, pageable);
        moderationService.listReports(null, ReportTargetType.COMMENT, pageable);
        moderationService.listReports(null, null, pageable);

        verify(reportRepository).findByStatusAndTargetTypeOrderByCreatedAtDesc(ReportStatus.PENDING, ReportTargetType.POST, pageable);
        verify(reportRepository).findByStatusOrderByCreatedAtDesc(ReportStatus.PENDING, pageable);
        verify(reportRepository).findByTargetTypeOrderByCreatedAtDesc(ReportTargetType.COMMENT, pageable);
        verify(reportRepository).findAllByOrderByCreatedAtDesc(pageable);
    }

    @Test
    void getReport_missing_throwsNotFound() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        when(reportRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> moderationService.getReport("missing"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getReport_nonAdmin_throwsForbidden() {
        CurrentUserContext.setForTests("plain-user", List.of("USER"));

        assertThatThrownBy(() -> moderationService.getReport("report-1"))
                .isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo("PERMISSION_DENIED");

        verify(reportRepository, never()).findById(any());
    }

    @Test
    void listReports_roleAdmin_succeeds() {
        CurrentUserContext.setForTests("admin-role", List.of("USER", " ROLE_ADMIN "));
        Pageable pageable = PageRequest.of(0, 20);
        when(reportRepository.findAllByOrderByCreatedAtDesc(pageable)).thenReturn(Page.empty());

        Page<Report> result = moderationService.listReports(null, null, pageable);

        assertThat(result).isEmpty();
        verify(reportRepository).findAllByOrderByCreatedAtDesc(pageable);
    }

    @Test
    void resolveReport_dismiss_setsStatusAndNeverPublishesEvent() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-1", "post-1", ReportTargetType.POST);
        when(reportRepository.findById("report-1")).thenReturn(Optional.of(report));
        when(reportRepository.resolveIfPending(eq("report-1"), eq(ReportStatus.DISMISSED), eq("admin-1"), any(), eq("not a violation")))
                .thenReturn(1);

        Report resolved = moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.DISMISS, "not a violation"));

        assertThat(resolved.getStatus()).isEqualTo(ReportStatus.DISMISSED);
        assertThat(resolved.getReviewedBy()).isEqualTo("admin-1");
        assertThat(resolved.getReviewedAt()).isNotNull();
        verify(kafkaTemplate, never()).send(any(), any(), any());
        verify(auditService).recordLocal("admin-1", "REPORT_DISMISS", "REPORT", "report-1",
                AdminAuditEvent.OUTCOME_SUCCESS, "not a violation", "POST:post-1");
    }

    @Test
    void resolveReport_removeContent_setsActionTakenAndPublishesContentRemovedEvent() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-1", "post-1", ReportTargetType.POST);
        when(reportRepository.findById("report-1")).thenReturn(Optional.of(report));
        when(reportRepository.resolveIfPending(eq("report-1"), eq(ReportStatus.ACTION_TAKEN), eq("admin-1"), any(), any()))
                .thenReturn(1);
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(acknowledged());

        Report resolved = moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "confirmed harassment"));

        assertThat(resolved.getStatus()).isEqualTo(ReportStatus.ACTION_TAKEN);

        ArgumentCaptor<ContentRemovedEvent> captor = ArgumentCaptor.forClass(ContentRemovedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.CONTENT_REMOVED), eq("post-1"), captor.capture());
        assertThat(captor.getValue().targetType()).isEqualTo("POST");
        assertThat(captor.getValue().targetId()).isEqualTo("post-1");
        assertThat(captor.getValue().reportId()).isEqualTo("report-1");
        verify(auditService).recordLocal("admin-1", "REPORT_REMOVE_CONTENT", "REPORT", "report-1",
                AdminAuditEvent.OUTCOME_SUCCESS, "confirmed harassment", "POST:post-1");
    }

    @Test
    void resolveReport_whenAuditRecordThrows_stillPublishesContentRemovedEvent() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-1", "review-1", ReportTargetType.POST);
        when(reportRepository.findById("report-1")).thenReturn(Optional.of(report));
        when(reportRepository.resolveIfPending(eq("report-1"), eq(ReportStatus.ACTION_TAKEN), eq("admin-1"), any(), any()))
                .thenReturn(1);
        doThrow(new IllegalStateException("audit db pool exhausted"))
                .when(auditService).recordLocal(any(), any(), any(), any(), eq(AdminAuditEvent.OUTCOME_SUCCESS), any(), any());
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(acknowledged());

        Report resolved = moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "violation"));

        assertThat(resolved.getStatus()).isEqualTo(ReportStatus.ACTION_TAKEN);
        verify(kafkaTemplate).send(eq(KafkaTopics.CONTENT_REMOVED), eq("review-1"), any(ContentRemovedEvent.class));
    }

    @Test
    void resolveReport_whenKafkaFutureFailsAsynchronously_throwsServiceUnavailable() {
        stubPendingRemoval();
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker unreachable")));

        assertPublishFailureIsRejected();
    }

    @Test
    void resolveReport_whenKafkaSendThrows_throwsServiceUnavailable() {
        stubPendingRemoval();
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenThrow(new RuntimeException("kafka down"));

        assertPublishFailureIsRejected();
    }

    @Test
    void resolveReport_whenBrokerDoesNotAcknowledgeInTime_throwsServiceUnavailable() throws Exception {
        stubPendingRemoval();
        CompletableFuture<SendResult<String, Object>> slowFuture = mock(CompletableFuture.class);
        when(slowFuture.get(10_000L, TimeUnit.MILLISECONDS)).thenThrow(new TimeoutException());
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(slowFuture);

        assertPublishFailureIsRejected();
    }

    @Test
    void resolveReport_whenInterruptedWhileWaitingForBroker_throwsAndRestoresInterruptFlag() {
        stubPendingRemoval();
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(new CompletableFuture<>());

        Thread.currentThread().interrupt();
        try {
            assertPublishFailureIsRejected();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void resolveReport_whenPublishAndFailureAuditBothFail_stillThrowsServiceUnavailable() {
        stubPendingRemoval();
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenThrow(new RuntimeException("kafka down"));
        doThrow(new IllegalStateException("audit db pool exhausted"))
                .when(auditService).recordLocal(any(), any(), any(), any(), eq(AdminAuditEvent.OUTCOME_FAILED), any(), any());

        assertThatThrownBy(() -> moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "violation")))
                .isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void resolveReport_removeContent_publishesBeforeCommitAndAuditsSuccessAfterCommit() {
        stubPendingRemoval();
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(acknowledged());

        TransactionSynchronizationManager.initSynchronization();
        try {
            Report resolved = moderationService.resolveReport("report-1",
                    new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "violation"));

            assertThat(resolved.getStatus()).isEqualTo(ReportStatus.ACTION_TAKEN);
            verify(kafkaTemplate, times(1))
                    .send(eq(KafkaTopics.CONTENT_REMOVED), eq("review-1"), any(ContentRemovedEvent.class));
            verify(auditService, never()).recordLocal(any(), any(), any(), any(), any(), any(), any());

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);

            verify(kafkaTemplate, times(1)).send(anyString(), anyString(), any());
            verify(auditService).recordLocal("admin-1", "REPORT_REMOVE_CONTENT", "REPORT", "report-1",
                    AdminAuditEvent.OUTCOME_SUCCESS, "violation", "POST:review-1");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static CompletableFuture<SendResult<String, Object>> acknowledged() {
        return CompletableFuture.completedFuture(mock(SendResult.class));
    }

    private void stubPendingRemoval() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-1", "review-1", ReportTargetType.POST);
        when(reportRepository.findById("report-1")).thenReturn(Optional.of(report));
        when(reportRepository.resolveIfPending(eq("report-1"), eq(ReportStatus.ACTION_TAKEN), eq("admin-1"), any(), any()))
                .thenReturn(1);
    }

    /** The thrown exception is what makes @Transactional roll the report back to PENDING at runtime. */
    private void assertPublishFailureIsRejected() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> moderationService.resolveReport("report-1",
                    new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "violation")))
                    .isInstanceOf(ServiceUnavailableException.class);

            assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
            verify(auditService, never()).recordLocal(any(), any(), any(), any(),
                    eq(AdminAuditEvent.OUTCOME_SUCCESS), any(), any());
            verify(auditService).recordLocal("admin-1", "REPORT_REMOVE_CONTENT", "REPORT", "report-1",
                    AdminAuditEvent.OUTCOME_FAILED, "violation", "EVENT_PUBLISH_FAILED");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void resolveReport_alreadyResolved_throwsConflictAndAuditsFailure() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-1", "post-1", ReportTargetType.POST);
        report.setStatus(ReportStatus.DISMISSED);
        when(reportRepository.findById("report-1")).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.DISMISS, null)))
                .isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo(ModerationService.REPORT_ALREADY_RESOLVED);

        verify(reportRepository, never()).resolveIfPending(any(), any(), any(), any(), any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
        verify(auditService).recordLocal("admin-1", "REPORT_DISMISS", "REPORT", "report-1",
                AdminAuditEvent.OUTCOME_FAILED, null, ModerationService.REPORT_ALREADY_RESOLVED);
    }

    /** Two admins read the same PENDING report; the second conditional UPDATE matches nothing. */
    @Test
    void resolveReport_concurrentDecisionLost_throwsConflictAndNeverPublishesRemoval() {
        CurrentUserContext.setForTests("admin-2", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-1", "post-1", ReportTargetType.POST);
        when(reportRepository.findById("report-1")).thenReturn(Optional.of(report));
        when(reportRepository.resolveIfPending(any(), any(), any(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "dup")))
                .isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo(ModerationService.REPORT_ALREADY_RESOLVED);

        verify(kafkaTemplate, never()).send(any(), any(), any());
        verify(auditService, never()).recordLocal(any(), any(), any(), any(),
                eq(AdminAuditEvent.OUTCOME_SUCCESS), any(), any());
        assertThat(report.getStatus()).isEqualTo(ReportStatus.PENDING);
    }

    @Test
    void resolveReport_nonAdmin_throwsForbiddenAndAuditsDenial() {
        CurrentUserContext.setForTests("plain-user", List.of("USER"));

        assertThatThrownBy(() -> moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.DISMISS, null)))
                .isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo("PERMISSION_DENIED");

        verify(reportRepository, never()).findById(any());
        verify(reportRepository, never()).resolveIfPending(any(), any(), any(), any(), any());
        verify(auditService).recordLocal("plain-user", "REPORT_DISMISS", "REPORT", "report-1",
                AdminAuditEvent.OUTCOME_DENIED, null, "PERMISSION_DENIED");
    }

    @Test
    void resolveReport_missingReport_auditsFailure() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        when(reportRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> moderationService.resolveReport("missing",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.DISMISS, null)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(auditService).recordLocal("admin-1", "REPORT_DISMISS", "REPORT", "missing",
                AdminAuditEvent.OUTCOME_FAILED, null, "REPORT_NOT_FOUND");
    }

    @Test
    void listAuditLogs_nonAdmin_throwsForbidden() {
        CurrentUserContext.setForTests("plain-user", List.of("USER"));

        assertThatThrownBy(() -> moderationService.listAuditLogs(null, null, null, null, PageRequest.of(0, 20)))
                .isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo("PERMISSION_DENIED");
        verify(auditService, never()).search(any(), any(), any(), any(), any());
    }

    @Test
    void listAuditLogs_admin_delegatesFilters() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Pageable pageable = PageRequest.of(0, 20);
        when(auditService.search("admin-1", "ACCOUNT", "acc-1", "ACCOUNT_BAN", pageable))
                .thenReturn(Page.empty());

        moderationService.listAuditLogs("admin-1", "ACCOUNT", "acc-1", "ACCOUNT_BAN", pageable);

        verify(auditService).search("admin-1", "ACCOUNT", "acc-1", "ACCOUNT_BAN", pageable);
    }

    /** Reels, Stories and Groups were removed from SE214 P0; old reports stay, new ones are refused. */
    @ParameterizedTest
    @EnumSource(value = ReportTargetType.class, names = {"REEL", "STORY", "GROUP"})
    void createReport_retiredTargetType_isRejectedWithoutSaving(ReportTargetType type) {
        CurrentUserContext.setForTests("reporter-1", List.of("USER"));

        assertThatThrownBy(() -> moderationService.createReport(
                new CreateReportRequest(type, "legacy-1", ReportReason.SPAM, null)))
                .isInstanceOf(BadRequestException.class);

        verify(reportRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ReportTargetType.class, names = {"REEL", "STORY", "GROUP"})
    void resolveReport_removeContentOnRetiredTarget_isRejectedAndLegacyReportCanStillBeDismissed(ReportTargetType type) {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-1", "legacy-1", type);
        when(reportRepository.findById("report-1")).thenReturn(Optional.of(report));
        when(reportRepository.resolveIfPending(eq("report-1"), eq(ReportStatus.DISMISSED), any(), any(), any()))
                .thenReturn(1);

        assertThatThrownBy(() -> moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "remove")))
                .isInstanceOf(BadRequestException.class);
        verify(kafkaTemplate, never()).send(any(), any(), any());
        assertThat(report.getStatus()).isEqualTo(ReportStatus.PENDING);

        Report dismissed = moderationService.resolveReport("report-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.DISMISS, "feature removed"));
        assertThat(dismissed.getStatus()).isEqualTo(ReportStatus.DISMISSED);
    }

    @Test
    void createAndResolve_fanpagePromotionReport_publishesContentRemovedEvent() {
        CurrentUserContext.setForTests("reporter-1", List.of("USER"));
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));

        Report created = moderationService.createReport(new CreateReportRequest(
                ReportTargetType.FANPAGE_PROMOTION, "promo-1", ReportReason.MISINFORMATION, "misleading claim"));
        assertThat(created.getStatus()).isEqualTo(ReportStatus.PENDING);
        assertThat(created.getTargetType()).isEqualTo(ReportTargetType.FANPAGE_PROMOTION);

        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report stored = pendingReport("report-promo-1", "promo-1", ReportTargetType.FANPAGE_PROMOTION);
        when(reportRepository.findById("report-promo-1")).thenReturn(Optional.of(stored));
        when(reportRepository.resolveIfPending(eq("report-promo-1"), eq(ReportStatus.ACTION_TAKEN), any(), any(), any()))
                .thenReturn(1);
        CompletableFuture<SendResult<String, Object>> okFuture = CompletableFuture.completedFuture(mock(SendResult.class));
        when(kafkaTemplate.send(eq(KafkaTopics.CONTENT_REMOVED), eq("promo-1"), any(ContentRemovedEvent.class)))
                .thenReturn(okFuture);

        Report resolved = moderationService.resolveReport("report-promo-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "false promo"));

        assertThat(resolved.getStatus()).isEqualTo(ReportStatus.ACTION_TAKEN);
        ArgumentCaptor<ContentRemovedEvent> captor = ArgumentCaptor.forClass(ContentRemovedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.CONTENT_REMOVED), eq("promo-1"), captor.capture());
        assertThat(captor.getValue().targetType()).isEqualTo("FANPAGE_PROMOTION");
        assertThat(captor.getValue().targetId()).isEqualTo("promo-1");
    }

    @Test
    void resolveReport_removeContentOnUser_throwsBadRequestAuditsFailureAndDoesNotResolve() {
        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        Report report = pendingReport("report-user-1", "user-bad-1", ReportTargetType.USER);
        when(reportRepository.findById("report-user-1")).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> moderationService.resolveReport("report-user-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.REMOVE_CONTENT, "harassment")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("ban the account");

        assertThat(report.getStatus()).isEqualTo(ReportStatus.PENDING);
        verify(reportRepository, never()).resolveIfPending(any(), any(), any(), any(), any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
        verify(auditService).recordLocal("admin-1", "REPORT_REMOVE_CONTENT", "REPORT", "report-user-1",
                AdminAuditEvent.OUTCOME_FAILED, "harassment", "UNSUPPORTED_USER_REMOVAL");
        verify(auditService, never()).recordLocal(any(), any(), any(), any(),
                eq(AdminAuditEvent.OUTCOME_SUCCESS), any(), any());

        // Dismissing a USER report still works normally.
        when(reportRepository.resolveIfPending(eq("report-user-1"), eq(ReportStatus.DISMISSED), eq("admin-1"), any(), eq("handled via ban")))
                .thenReturn(1);
        Report dismissed = moderationService.resolveReport("report-user-1",
                new ResolveReportRequest(ResolveReportRequest.ModerationAction.DISMISS, "handled via ban"));
        assertThat(dismissed.getStatus()).isEqualTo(ReportStatus.DISMISSED);
    }

    @Test
    void createReport_duplicatePendingBySameReporter_throwsConflictAndNeverSaves() {
        CurrentUserContext.setForTests("reporter-1", List.of("USER"));
        when(reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatus(
                "reporter-1", ReportTargetType.POST, "post-1", ReportStatus.PENDING)).thenReturn(true);

        assertThatThrownBy(() -> moderationService.createReport(
                new CreateReportRequest(ReportTargetType.POST, "post-1", ReportReason.SPAM, "dup")))
                .isInstanceOf(ConflictException.class)
                .extracting("code").isEqualTo(ModerationService.DUPLICATE_PENDING_REPORT);

        verify(reportRepository, never()).save(any());
    }
}
