package com.socialapp.reaction.controller;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.ReactionType;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.reaction.dto.ReactionSummaryResponse;
import com.socialapp.reaction.entity.Reaction;
import com.socialapp.reaction.service.ReactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReactionControllerTest {

    private ReactionService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(ReactionService.class);
        mvc = MockMvcBuilders.standaloneSetup(new ReactionController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void upsertOnClosedPlace_returns409PlaceClosed() throws Exception {
        when(service.upsert(any())).thenThrow(
                new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED, "Place closed"));

        mvc.perform(put("/api/reactions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"closed-post\",\"type\":\"LIKE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
    }

    @Test
    void historyEndpoints_return200OnClosedPlace() throws Exception {
        when(service.getSummary(TargetType.POST, "closed-post"))
                .thenReturn(new ReactionSummaryResponse(Map.of(ReactionType.LIKE, 2L), 2L));
        when(service.getMyReaction(TargetType.POST, "closed-post"))
                .thenReturn(Optional.of(Reaction.builder()
                        .id("r-1").targetType(TargetType.POST).targetId("closed-post")
                        .userId("user-1").type(ReactionType.LIKE).build()));

        mvc.perform(get("/api/reactions/summary").param("targetType", "POST").param("targetId", "closed-post"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2));

        mvc.perform(get("/api/reactions/me").param("targetType", "POST").param("targetId", "closed-post"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.type").value("LIKE"));
    }
}
