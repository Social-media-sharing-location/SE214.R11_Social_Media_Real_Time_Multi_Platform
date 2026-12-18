package com.socialapp.moderation.controller;

import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.moderation.dto.ResolveReportRequest;
import com.socialapp.moderation.entity.Report;
import com.socialapp.moderation.entity.ReportReason;
import com.socialapp.moderation.entity.ReportStatus;
import com.socialapp.moderation.entity.ReportTargetType;
import com.socialapp.moderation.service.ModerationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ModerationControllerTest {

    private ModerationService moderationService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        moderationService = mock(ModerationService.class);
        mvc = MockMvcBuilders.standaloneSetup(new ModerationController(moderationService))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void auditLogs_clampsPageSizeAndIgnoresArbitraryClientSort() throws Exception {
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        when(moderationService.listAuditLogs(eq("admin-1"), eq("ACCOUNT"), eq("u1"), eq("ACCOUNT_BAN"), captor.capture()))
                .thenReturn(Page.empty());

        mvc.perform(get("/api/moderation/audit-logs")
                        .param("actorId", "admin-1")
                        .param("targetType", "ACCOUNT")
                        .param("targetId", "u1")
                        .param("action", "ACCOUNT_BAN")
                        .param("page", "1")
                        .param("size", "999")
                        .param("sort", "nonExistentColumn,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(moderationService).listAuditLogs(eq("admin-1"), eq("ACCOUNT"), eq("u1"), eq("ACCOUNT_BAN"), captor.capture());
        Pageable passed = captor.getValue();
        assertThat(passed.getPageNumber()).isEqualTo(1);
        assertThat(passed.getPageSize()).isEqualTo(ModerationController.MAX_AUDIT_PAGE_SIZE);
        assertThat(passed.getSort().isUnsorted()).isTrue();
    }

    @Test
    void listReports_forwardsStatusAndTargetFilters() throws Exception {
        Report sample = Report.builder()
                .id("rep-1")
                .reporterId("user-2")
                .targetType(ReportTargetType.POST)
                .targetId("post-1")
                .reason(ReportReason.SPAM)
                .status(ReportStatus.PENDING)
                .build();
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        when(moderationService.listReports(eq(ReportStatus.PENDING), eq(ReportTargetType.POST), captor.capture()))
                .thenReturn(new PageImpl<>(List.of(sample), PageRequest.of(0, 1), 3));

        mvc.perform(get("/api/moderation/reports")
                        .param("status", "PENDING")
                        .param("targetType", "POST")
                        .param("page", "0")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.content[0].id").value("rep-1"));

        assertThat(captor.getValue().getPageNumber()).isEqualTo(0);
        assertThat(captor.getValue().getPageSize()).isEqualTo(1);
    }

    @Test
    void listReports_clampsOversizedPageSizeAndDropsSort() throws Exception {
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        when(moderationService.listReports(eq(null), eq(null), captor.capture()))
                .thenReturn(Page.empty());

        mvc.perform(get("/api/moderation/reports")
                        .param("page", "2")
                        .param("size", "999")
                        .param("sort", "createdAt,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        Pageable passed = captor.getValue();
        assertThat(passed.getPageNumber()).isEqualTo(2);
        assertThat(passed.getPageSize()).isEqualTo(ModerationController.MAX_AUDIT_PAGE_SIZE);
        assertThat(passed.getSort().isUnsorted()).isTrue();
    }

    @Test
    void getReport_andResolveReport_returnSuccessPayload() throws Exception {
        Report pending = Report.builder()
                .id("rep-1")
                .reporterId("user-2")
                .targetType(ReportTargetType.POST)
                .targetId("post-1")
                .reason(ReportReason.SPAM)
                .status(ReportStatus.PENDING)
                .build();
        Report dismissed = Report.builder()
                .id("rep-1")
                .reporterId("user-2")
                .targetType(ReportTargetType.POST)
                .targetId("post-1")
                .reason(ReportReason.SPAM)
                .status(ReportStatus.DISMISSED)
                .resolutionNote("checked")
                .build();
        when(moderationService.getReport("rep-1")).thenReturn(pending);
        when(moderationService.resolveReport(eq("rep-1"), any(ResolveReportRequest.class))).thenReturn(dismissed);

        mvc.perform(get("/api/moderation/reports/rep-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("rep-1"));

        mvc.perform(put("/api/moderation/reports/rep-1/resolve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DISMISS\",\"note\":\"checked\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("DISMISSED"));
    }

    @Test
    void adminEndpoints_whenForbidden_return403PermissionDenied() throws Exception {
        ForbiddenException denied = new ForbiddenException("PERMISSION_DENIED", "Admin access required");
        when(moderationService.listReports(any(), any(), any())).thenThrow(denied);
        when(moderationService.getReport("rep-1")).thenThrow(denied);
        when(moderationService.resolveReport(eq("rep-1"), any(ResolveReportRequest.class))).thenThrow(denied);
        when(moderationService.listAuditLogs(any(), any(), any(), any(), any())).thenThrow(denied);

        mvc.perform(get("/api/moderation/reports"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        mvc.perform(get("/api/moderation/reports/rep-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        mvc.perform(put("/api/moderation/reports/rep-1/resolve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DISMISS\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        mvc.perform(get("/api/moderation/audit-logs"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
    }

    @Test
    void myReports_clampsOversizedPageSizeAndDropsArbitrarySort() throws Exception {
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        when(moderationService.getMyReports(captor.capture())).thenReturn(Page.empty());

        mvc.perform(get("/api/moderation/reports/mine")
                        .param("page", "1")
                        .param("size", "999")
                        .param("sort", "nonExistentColumn,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        Pageable passed = captor.getValue();
        assertThat(passed.getPageNumber()).isEqualTo(1);
        assertThat(passed.getPageSize()).isEqualTo(ModerationController.MAX_AUDIT_PAGE_SIZE);
        assertThat(passed.getSort().isUnsorted()).isTrue();
    }
}
