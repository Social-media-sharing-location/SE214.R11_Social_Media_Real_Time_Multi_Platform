package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PlaceLinkedPostService;
import com.socialapp.post.service.PostPayloadFailure;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ShareControllerTest {
    private final PlaceLinkedPostService typed = mock(PlaceLinkedPostService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ShareController(typed))
            .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler()).build();
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void authenticate() {
        CurrentUserContext.setForTests("member", List.of("USER"));
    }

    @AfterEach
    void clearContext() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void patchDelegatesWithIdempotencyKeyAndWrapsResponse() throws Exception {
        when(typed.updateShare(eq("s-1"), any(), eq("k-1"))).thenReturn(mapper.readTree(
                "{\"postId\":\"s-1\",\"postType\":\"SHARE\",\"editCount\":1,\"remainingEdits\":1,\"version\":2}"));
        mvc.perform(patch("/api/shares/s-1").header("Idempotency-Key", "k-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Edited\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.postType").value("SHARE"))
                .andExpect(jsonPath("$.data.editCount").value(1));
        verify(typed).updateShare(eq("s-1"), eq(mapper.readTree("{\"content\":\"Edited\"}")), eq("k-1"));
    }

    @Test
    void limitFailureIsSurfacedAs409WithEditCount() throws Exception {
        when(typed.updateShare(any(), any(), any())).thenThrow(new PostPayloadFailure(409, "SHARE_EDIT_LIMIT_REACHED",
                "Maximum 2 edits allowed per share", Map.of("editCount", 2, "currentVersion", 3L)));
        mvc.perform(patch("/api/shares/s-1").header("Idempotency-Key", "k-3")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Third\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SHARE_EDIT_LIMIT_REACHED"))
                .andExpect(jsonPath("$.details.editCount").value(2));
    }

    @Test
    void controllerOnlyForwardsAndServiceDecidesMissingKeyAndAuthentication() throws Exception {
        doThrow(new PostPayloadFailure(400, "BAD_REQUEST", "Idempotency-Key is required")).when(typed).updateShare(any(), any(), isNull());
        mvc.perform(patch("/api/shares/s-1").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"x\"}"))
                .andExpect(status().isBadRequest());
        doThrow(new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required")).when(typed).updateShare(any(), any(), eq("k"));
        mvc.perform(patch("/api/shares/s-1").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }
}
