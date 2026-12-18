package com.socialapp.notification.controller;

import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.notification.service.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NotificationControllerTest {

    private NotificationService notificationService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        notificationService = mock(NotificationService.class);
        mvc = MockMvcBuilders.standaloneSetup(new NotificationController(notificationService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void getMine_rejectsInvalidPaginationWith400() throws Exception {
        CurrentUserContext.setForTests("alice", List.of("USER"));

        mvc.perform(get("/api/notifications/me").param("page", "-1").param("size", "20"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/notifications/me").param("page", "0").param("size", "0"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/notifications/me").param("page", "0").param("size", "101"))
                .andExpect(status().isBadRequest());

        verify(notificationService, never()).getMyNotifications(any(), any());

        when(notificationService.getMyNotifications(eq("alice"), any())).thenReturn(Page.empty());
        mvc.perform(get("/api/notifications/me").param("page", "0").param("size", "50"))
                .andExpect(status().isOk());
    }
}
