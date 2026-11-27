package com.socialapp.chat.controller;

import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.service.ChatRequestService;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatRequestControllerTest {

    private ChatRequestService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(ChatRequestService.class);
        mvc = MockMvcBuilders.standaloneSetup(new ChatRequestController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        CurrentUserContext.setForTests("user", List.of("USER"));
    }

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    private ChatRequestService.View view(String id, String fanpageId, ChatRequestStatus statusValue, String convId) {
        return new ChatRequestService.View(
                id,
                fanpageId == null ? "user" : null,
                fanpageId,
                "bob",
                "hi",
                statusValue,
                convId,
                Instant.parse("2026-11-26T08:00:00Z"),
                null);
    }

    @Test
    void send_personalRequestReturns201WhenCreatedAnd200OnRetry() throws Exception {
        when(service.send("user", "bob", null, "hi"))
                .thenReturn(new ChatRequestService.SendResult(view("req-1", null, ChatRequestStatus.PENDING, null), true))
                .thenReturn(new ChatRequestService.SendResult(view("req-1", null, ChatRequestStatus.PENDING, null), false));

        mvc.perform(post("/api/chat/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recipientId\":\"bob\",\"note\":\"hi\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value("req-1"));

        mvc.perform(post("/api/chat/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recipientId\":\"bob\",\"note\":\"hi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("req-1"));
    }

    @Test
    void send_fanpageIdMayComeFromHeaderAndMismatchedBodyHeaderIsBadRequest() throws Exception {
        when(service.send("user", "bob", "page-1", null))
                .thenReturn(new ChatRequestService.SendResult(view("req-fp", "page-1", ChatRequestStatus.PENDING, null), true));

        mvc.perform(post("/api/chat/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Fanpage-Id", "page-1")
                        .content("{\"recipientId\":\"bob\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fanpageId").value("page-1"));

        mvc.perform(post("/api/chat/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Fanpage-Id", "page-1")
                        .content("{\"recipientId\":\"bob\",\"fanpageId\":\"page-2\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void send_missingOrMalformedBodyReturnsBadRequest() throws Exception {
        mvc.perform(post("/api/chat/requests").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/chat/requests").contentType(MediaType.APPLICATION_JSON).content("{not-json"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void listAndPathAliasesSupportIncomingAndOutgoingBoxes() throws Exception {
        when(service.incoming("user")).thenReturn(List.of(view("in-1", null, ChatRequestStatus.PENDING, null)));
        when(service.outgoing("user")).thenReturn(List.of(view("out-1", null, ChatRequestStatus.PENDING, null)));
        when(service.outgoingForFanpage("page-1", "user"))
                .thenReturn(List.of(view("fp-out-1", "page-1", ChatRequestStatus.PENDING, null)));

        mvc.perform(get("/api/chat/requests?box=incoming"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("in-1"));
        mvc.perform(get("/api/chat/requests/incoming"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("in-1"));
        mvc.perform(get("/api/chat/requests/outgoing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("out-1"));
        mvc.perform(get("/api/chat/requests/outgoing?fanpageId=page-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("fp-out-1"));
        mvc.perform(get("/api/chat/requests?box=outgoing").header("X-Fanpage-Id", "page-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("fp-out-1"));
        mvc.perform(get("/api/chat/requests/outgoing?fanpageId=page-1").header("X-Fanpage-Id", "page-2"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/chat/requests?box=incoming&fanpageId=page-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/chat/requests?box=invalid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void acceptAndRejectDelegateToService() throws Exception {
        when(service.accept("req-1", "user"))
                .thenReturn(view("req-1", null, ChatRequestStatus.ACCEPTED, "dm:bob:user"));
        when(service.reject("req-2", "user"))
                .thenReturn(view("req-2", null, ChatRequestStatus.REJECTED, null));

        mvc.perform(post("/api/chat/requests/req-1/accept"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.conversationId").value("dm:bob:user"));
        mvc.perform(post("/api/chat/requests/req-2/reject"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        verify(service).accept("req-1", "user");
        verify(service).reject("req-2", "user");
    }
}
