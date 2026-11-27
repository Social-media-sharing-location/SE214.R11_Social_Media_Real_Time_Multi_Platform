package com.socialapp.moderation.controller;

import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.moderation.service.ModerationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
}
