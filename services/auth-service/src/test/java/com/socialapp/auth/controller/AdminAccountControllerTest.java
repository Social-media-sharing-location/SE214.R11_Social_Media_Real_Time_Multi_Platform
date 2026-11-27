package com.socialapp.auth.controller;

import com.socialapp.auth.dto.AccountStatusResponse;
import com.socialapp.auth.entity.AccountStatus;
import com.socialapp.auth.error.AuthExceptionHandler;
import com.socialapp.auth.service.AccountAdminService;
import com.socialapp.common.exception.ApiException;
import com.socialapp.common.exception.ForbiddenException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminAccountControllerTest {

    private AccountAdminService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(AccountAdminService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AdminAccountController(service))
                .setControllerAdvice(new AuthExceptionHandler())
                .build();
    }

    @Test
    void ban_validRequest_returnsAccountStatusWithoutSensitiveFields() throws Exception {
        when(service.ban("u1", "repeated spam")).thenReturn(new AccountStatusResponse("u1", AccountStatus.BANNED));

        mvc.perform(put("/api/auth/admin/accounts/u1/ban")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"repeated spam\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accountId").value("u1"))
                .andExpect(jsonPath("$.data.status").value("BANNED"))
                .andExpect(jsonPath("$.data.email").doesNotExist())
                .andExpect(jsonPath("$.data.phone").doesNotExist());
    }

    @Test
    void ban_blankReason_returnsBadRequestValidationError() throws Exception {
        mvc.perform(put("/api/auth/admin/accounts/u1/ban")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(AuthExceptionHandler.VALIDATION_ERROR));
        verifyNoInteractions(service);
    }

    @Test
    void malformedJson_returnsBadRequestNotServerError() throws Exception {
        mvc.perform(put("/api/auth/admin/accounts/u1/ban")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(AuthExceptionHandler.MALFORMED_REQUEST));
        verifyNoInteractions(service);
    }

    @Test
    void nonAdminAndConflict_returnCodedErrors() throws Exception {
        when(service.ban("u1", "spam"))
                .thenThrow(new ForbiddenException("PERMISSION_DENIED", "Admin access required"));
        mvc.perform(put("/api/auth/admin/accounts/u1/ban")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"spam\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        when(service.unban("u1", "appeal"))
                .thenThrow(new ApiException(HttpStatus.CONFLICT, "ACCOUNT_NOT_BANNED", "Account is not banned"));
        mvc.perform(put("/api/auth/admin/accounts/u1/unban")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"appeal\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_BANNED"));
    }
}
