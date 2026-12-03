package com.socialapp.reaction.controller;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.reaction.entity.SavedItem;
import com.socialapp.reaction.service.SavedItemService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SavedItemControllerTest {

    private SavedItemService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(SavedItemService.class);
        mvc = MockMvcBuilders.standaloneSetup(new SavedItemController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listMine_invalidPageOrSize_returns400BadRequestWithoutCallingService() throws Exception {
        int[][] invalidParams = {
                {-1, 20},
                {0, 0},
                {0, 101}
        };

        for (int[] pair : invalidParams) {
            mvc.perform(get("/api/saved/mine")
                            .param("page", String.valueOf(pair[0]))
                            .param("size", String.valueOf(pair[1])))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.message").value(
                            "Invalid page parameters: page must be >= 0 and size must be between 1 and 100"));
        }

        verifyNoInteractions(service);
    }

    @Test
    void listMine_validBoundarySizes1And100_return200AndForwardPageable() throws Exception {
        when(service.listMine(any())).thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 1), 0));

        for (int size : new int[]{1, 100}) {
            mvc.perform(get("/api/saved/mine")
                            .param("page", "0")
                            .param("size", String.valueOf(size)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
            verify(service).listMine(PageRequest.of(0, size, Sort.by(Sort.Direction.DESC, "createdAt")));
        }
    }

    @Test
    void save_onClosedPlace_returns409PlaceClosed() throws Exception {
        when(service.save(any())).thenThrow(
                new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED, "Place closed"));

        mvc.perform(put("/api/saved")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"closed-post\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
    }

    @Test
    void saveUnsaveGetMineAndListMine_validRequests_returnOkEnvelopes() throws Exception {
        SavedItem saved = SavedItem.builder()
                .id("saved-1")
                .targetType(TargetType.POST)
                .targetId("post-1")
                .targetOwnerId("author-1")
                .userId("viewer-1")
                .build();

        when(service.save(any())).thenReturn(saved);
        when(service.getMine(TargetType.POST, "post-1")).thenReturn(Optional.of(saved));
        when(service.getMine(TargetType.POST, "post-absent")).thenReturn(Optional.empty());
        when(service.listMine(any())).thenReturn(new PageImpl<>(List.of(saved), PageRequest.of(0, 20), 1));

        mvc.perform(put("/api/saved")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"post-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("saved-1"))
                .andExpect(jsonPath("$.data.targetId").value("post-1"));

        mvc.perform(get("/api/saved/me")
                        .param("targetType", "POST")
                        .param("targetId", "post-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("saved-1"))
                .andExpect(jsonPath("$.data.targetId").value("post-1"));

        mvc.perform(get("/api/saved/me")
                        .param("targetType", "POST")
                        .param("targetId", "post-absent"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").doesNotExist());

        mvc.perform(get("/api/saved/mine")
                        .param("page", "0")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].id").value("saved-1"))
                .andExpect(jsonPath("$.data.content[0].targetId").value("post-1"))
                .andExpect(jsonPath("$.data.totalElements").value(1));

        mvc.perform(delete("/api/saved")
                        .param("targetType", "POST")
                        .param("targetId", "post-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").doesNotExist());

        verify(service).unsave(TargetType.POST, "post-1");
    }
}
