package com.socialapp.comment.controller;

import com.socialapp.comment.entity.Comment;
import com.socialapp.comment.service.CommentService;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The public payload must never carry the target owner, which is a REVIEW author's identity. */
class CommentControllerTest {

    private CommentService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(CommentService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CommentController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private Comment comment() {
        return Comment.builder().id("c-1").targetType(TargetType.POST).targetId("review-1")
                .authorId("commenter").targetOwnerId("reviewer-secret").content("Hi").build();
    }

    @Test
    void listResponse_omitsTargetOwner() throws Exception {
        when(service.getTopLevelComments(eq(TargetType.POST), eq("review-1"), any()))
                .thenReturn(new PageImpl<>(List.of(comment())));

        mvc.perform(get("/api/comments").param("targetType", "POST").param("targetId", "review-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].id").value("c-1"))
                .andExpect(jsonPath("$.data.content[0].authorId").value("commenter"))
                .andExpect(jsonPath("$.data.content[0].targetOwnerId").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].deleted").doesNotExist());
    }

    @Test
    void createResponse_omitsTargetOwner() throws Exception {
        when(service.createComment(any())).thenReturn(comment());

        mvc.perform(post("/api/comments").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"review-1\",\"content\":\"Hi\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value("c-1"))
                .andExpect(jsonPath("$.data.targetOwnerId").doesNotExist());
    }

    @Test
    void repliesResponse_omitsTargetOwner() throws Exception {
        when(service.getReplies(eq("parent"), any())).thenReturn(new PageImpl<>(List.of(comment())));

        mvc.perform(get("/api/comments/parent/replies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].targetOwnerId").doesNotExist());
    }

    @Test
    void createAndUpdateOnClosedPlace_return409PlaceClosed() throws Exception {
        when(service.createComment(any())).thenThrow(
                new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED, "Place closed"));
        when(service.updateComment(eq("c-1"), any())).thenThrow(
                new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED, "Place closed"));

        mvc.perform(post("/api/comments").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"closed-post\",\"content\":\"Reply\",\"parentCommentId\":\"c-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));

        mvc.perform(put("/api/comments/c-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Edited\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
    }

    @Test
    void invalidPagination_returnsBadRequest_230() throws Exception {
        mvc.perform(get("/api/comments").param("targetType", "POST").param("targetId", "p-1").param("page", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/comments").param("targetType", "POST").param("targetId", "p-1").param("size", "0"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/comments").param("targetType", "POST").param("targetId", "p-1").param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/comments/c-1/replies").param("page", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/comments/c-1/replies").param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void internalCommentControllerIsHiddenFromOpenApi() {
        org.assertj.core.api.Assertions.assertThat(
                InternalCommentAccessController.class.isAnnotationPresent(io.swagger.v3.oas.annotations.Hidden.class))
                .isTrue();
    }
}
