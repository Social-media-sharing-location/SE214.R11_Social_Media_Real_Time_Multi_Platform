package com.socialapp.moderation.service;

import com.socialapp.common.event.AdminAuditEvent;
import com.socialapp.moderation.entity.AdminAuditLog;
import com.socialapp.moderation.repository.AdminAuditLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminAuditServiceTest {

    @Mock
    private AdminAuditLogRepository repository;

    private AdminAuditService service;

    @BeforeEach
    void setUp() {
        service = new AdminAuditService(repository);
    }

    private static AdminAuditEvent event(String id, String reason, String detail) {
        return new AdminAuditEvent(id, "admin-1", "ACCOUNT_BAN", "ACCOUNT", "acc-1",
                AdminAuditEvent.OUTCOME_SUCCESS, reason, detail, "auth-service", Instant.parse("2026-11-26T00:00:00Z"));
    }

    @Test
    void store_newEvent_persistsActorTargetActionOutcomeAndTime() {
        when(repository.existsById("evt-1")).thenReturn(false);

        service.store(event("evt-1", "spam bot", "REFRESH_TOKENS_REVOKED:2"));

        ArgumentCaptor<AdminAuditLog> captor = ArgumentCaptor.forClass(AdminAuditLog.class);
        verify(repository).saveAndFlush(captor.capture());
        AdminAuditLog saved = captor.getValue();
        assertThat(saved.getId()).isEqualTo("evt-1");
        assertThat(saved.getActorId()).isEqualTo("admin-1");
        assertThat(saved.getAction()).isEqualTo("ACCOUNT_BAN");
        assertThat(saved.getTargetType()).isEqualTo("ACCOUNT");
        assertThat(saved.getTargetId()).isEqualTo("acc-1");
        assertThat(saved.getOutcome()).isEqualTo("SUCCESS");
        assertThat(saved.getReason()).isEqualTo("spam bot");
        assertThat(saved.getDetail()).isEqualTo("REFRESH_TOKENS_REVOKED:2");
        assertThat(saved.getSourceService()).isEqualTo("auth-service");
        assertThat(saved.getOccurredAt()).isEqualTo(Instant.parse("2026-11-26T00:00:00Z"));
    }

    @Test
    void store_redeliveredEvent_isIgnored() {
        when(repository.existsById("evt-1")).thenReturn(true);

        service.store(event("evt-1", "spam bot", null));

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void store_incompleteEvent_isIgnored() {
        service.store(new AdminAuditEvent(null, "admin-1", "ACCOUNT_BAN", "ACCOUNT", "acc-1",
                "SUCCESS", null, null, "auth-service", Instant.now()));

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void store_longReasonAndDetail_areTruncatedToColumnLimits() {
        when(repository.existsById("evt-2")).thenReturn(false);

        service.store(event("evt-2", "x".repeat(2_000), "POST:" + "y".repeat(400)));

        ArgumentCaptor<AdminAuditLog> captor = ArgumentCaptor.forClass(AdminAuditLog.class);
        verify(repository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getReason()).hasSize(AdminAuditService.MAX_REASON_LENGTH);
        assertThat(captor.getValue().getDetail()).hasSize(AdminAuditService.MAX_DETAIL_LENGTH);
    }

    @Test
    void store_dataIntegrityViolation_verifiesDuplicateStateWithoutThrowing() {
        // Case 1: concurrent duplicate insert (existsById false before save, true after race)
        when(repository.existsById("evt-dup")).thenReturn(false, true);
        doThrow(new DataIntegrityViolationException("pk duplicate")).when(repository).saveAndFlush(any());

        assertThatCode(() -> service.store(event("evt-dup", "spam", null))).doesNotThrowAnyException();
        verify(repository, times(2)).existsById("evt-dup");

        // Case 2: non-duplicate constraint error (existsById stays false) -> logged, not rethrown to caller
        when(repository.existsById("evt-bad")).thenReturn(false, false);
        assertThatCode(() -> service.store(event("evt-bad", "spam", null))).doesNotThrowAnyException();
        verify(repository, times(2)).existsById("evt-bad");
    }

    @Test
    void search_stripsClientSortAndClampsPageSize() {
        when(repository.search(any(), any(), any(), any(), any())).thenReturn(Page.empty());

        service.search(" admin-1 ", " ", "acc-1", null,
                PageRequest.of(2, 500, Sort.by("nonExistentColumn")));

        ArgumentCaptor<Pageable> pageCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).search(
                org.mockito.ArgumentMatchers.eq("admin-1"),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq("acc-1"),
                org.mockito.ArgumentMatchers.isNull(),
                pageCaptor.capture());
        assertThat(pageCaptor.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pageCaptor.getValue().getPageSize()).isEqualTo(AdminAuditService.MAX_PAGE_SIZE);
        assertThat(pageCaptor.getValue().getSort().isUnsorted()).isTrue();
    }
}
