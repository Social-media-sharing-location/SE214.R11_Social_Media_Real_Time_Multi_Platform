package com.socialapp.comment.controller;

import com.socialapp.comment.entity.Comment;
import com.socialapp.comment.service.CommentService;
import com.socialapp.common.enums.TargetType;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The public payload must never carry the target owner, which is a REVIEW author's identity. */
class CommentControllerTest {

    private CommentService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(CommentService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CommentController(service)).build();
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
}
