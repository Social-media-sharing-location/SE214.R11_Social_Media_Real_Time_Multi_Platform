package com.socialapp.chat.controller;

import com.socialapp.chat.service.ChatService;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import io.swagger.v3.oas.annotations.Hidden;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatControllerAndInternalMediaTest {

    private ChatService chatService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        chatService = mock(ChatService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new ChatController(chatService),
                        new InternalChatMediaController(chatService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void internalChatMediaControllerIsHiddenAndReturnsAllowedBoolean() throws Exception {
        assertThat(InternalChatMediaController.class.isAnnotationPresent(Hidden.class)).isTrue();
        when(chatService.canViewMedia("med-1", "alice")).thenReturn(true);
        when(chatService.canViewMedia("med-1", "eve")).thenReturn(false);

        mvc.perform(get("/internal/chat/media-access")
                        .param("mediaId", "med-1")
                        .param("viewerId", "alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true));

        mvc.perform(get("/internal/chat/media-access")
                        .param("mediaId", "med-1")
                        .param("viewerId", "eve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false));
    }

    @Test
    void getMessages_rejectsInvalidPaginationWith400() throws Exception {
        CurrentUserContext.setForTests("alice", List.of("USER"));

        mvc.perform(get("/api/chat/conversations/conv-1/messages").param("page", "-1").param("size", "20"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/chat/conversations/conv-1/messages").param("page", "0").param("size", "0"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/chat/conversations/conv-1/messages").param("page", "0").param("size", "101"))
                .andExpect(status().isBadRequest());

        verify(chatService, never()).getMessages(any(), any(), any());

        when(chatService.getMessages(eq("conv-1"), eq("alice"), any())).thenReturn(Page.empty());
        mvc.perform(get("/api/chat/conversations/conv-1/messages").param("page", "0").param("size", "50"))
                .andExpect(status().isOk());
    }

    @Test
    void presenceEndpointsRequireAuthAndPassViewerId() throws Exception {
        mvc.perform(get("/api/chat/presence/bob"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/chat/presence/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[\"bob\"]}"))
                .andExpect(status().isUnauthorized());

        CurrentUserContext.setForTests("alice", List.of("USER"));
        when(chatService.isOnline("alice", "bob")).thenReturn(false);
        when(chatService.onlineStatuses("alice", List.of("bob"))).thenReturn(Map.of("bob", false));

        mvc.perform(get("/api/chat/presence/bob"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.online").value(false));

        mvc.perform(post("/api/chat/presence/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[\"bob\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bob").value(false));
    }
}
