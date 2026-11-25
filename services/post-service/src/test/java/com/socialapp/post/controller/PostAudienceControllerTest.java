package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PostAudienceService;
import com.socialapp.post.service.PostPayloadFailure;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PostAudienceControllerTest {
    private final PostAudienceService service = mock(PostAudienceService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new PostAudienceController(service))
            .setControllerAdvice(new GlobalExceptionHandler(), new PostPayloadExceptionHandler()).build();

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void placePostListIsPrivateNoStoreAndPassesViewerPagingAndFanpageContext() throws Exception {
        CurrentUserContext.setForTests("viewer", List.of("USER"));
        when(service.listPlacePosts("p1", "viewer", "page", 2, 10)).thenReturn(
                new PageResponse<>(List.of(mapper.createObjectNode().put("postId", "x")), 2, 10, 21, 3, true));
        mvc.perform(get("/api/places/p1/posts").param("page", "2").param("size", "10").param("actingFanpageId", "page"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.allOf(
                        Matchers.containsString("no-store"), Matchers.containsString("private"))))
                .andExpect(jsonPath("$.data.totalElements").value(21))
                .andExpect(jsonPath("$.data.content[0].postId").value("x"));
        verify(service).listPlacePosts("p1", "viewer", "page", 2, 10);
    }

    @Test
    void placePostListDefaultsToTheFirstPageOfTwentyForAGuest() throws Exception {
        when(service.listPlacePosts(eq("p1"), isNull(), isNull(), eq(0), eq(20)))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, true));
        mvc.perform(get("/api/places/p1/posts")).andExpect(status().isOk());
        verify(service).listPlacePosts(eq("p1"), isNull(), isNull(), eq(0), eq(20));
    }

    @Test
    void updateVisibilityIsPrivateNoStoreAndForwardsKeyAndBody() throws Exception {
        when(service.updateVisibility(eq("p1"), any(), eq("k-1")))
                .thenReturn(mapper.createObjectNode().put("postId", "p1").put("visibility", "PUBLIC"));
        mvc.perform(patch("/api/posts/p1/visibility").header("Idempotency-Key", "k-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"visibility\":\"PUBLIC\",\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.allOf(
                        Matchers.containsString("no-store"), Matchers.containsString("private"))))
                .andExpect(jsonPath("$.data.visibility").value("PUBLIC"));
        verify(service).updateVisibility(eq("p1"), eq(mapper.readTree("{\"visibility\":\"PUBLIC\",\"expectedVersion\":1}")), eq("k-1"));
    }

    @Test
    void failuresKeepTheirStatusAndCode() throws Exception {
        when(service.listPlacePosts(any(), any(), any(), eq(0), eq(20)))
                .thenThrow(new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found"));
        mvc.perform(get("/api/places/gone/posts"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PLACE_NOT_FOUND"));
        when(service.updateVisibility(any(), any(), any()))
                .thenThrow(new PostPayloadFailure(409, "VISIBILITY_DOWNGRADE_NOT_ALLOWED", "A published Post cannot go back to FRIENDS"));
        mvc.perform(patch("/api/posts/p1/visibility").header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"visibility\":\"FRIENDS\",\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIBILITY_DOWNGRADE_NOT_ALLOWED"));
    }
}
