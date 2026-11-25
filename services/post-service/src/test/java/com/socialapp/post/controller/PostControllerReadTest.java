package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.service.PlaceLinkedPostService;
import com.socialapp.post.service.PostPayloadFailure;
import com.socialapp.post.service.PostService;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/posts/{id}: the optional actingFanpageId is forwarded and the response is never cached for other viewers. */
class PostControllerReadTest {
    private final PostService service = mock(PostService.class);
    private final PlaceLinkedPostService typed = mock(PlaceLinkedPostService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new PostController(service, mapper, typed))
            .setControllerAdvice(new GlobalExceptionHandler(), new PostPayloadExceptionHandler()).build();

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void forwardsViewerAndFanpageContextAndIsPrivateNoStore() throws Exception {
        CurrentUserContext.setForTests("viewer", List.of("USER"));
        when(typed.read("p1", "viewer", "page")).thenReturn(Optional.of(mapper.createObjectNode().put("postId", "p1")));
        mvc.perform(get("/api/posts/p1").param("actingFanpageId", "page"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", Matchers.allOf(
                        Matchers.containsString("no-store"), Matchers.containsString("private"))))
                .andExpect(jsonPath("$.data.postId").value("p1"));
        verify(typed).read("p1", "viewer", "page");
    }

    @Test
    void withoutFanpageContextTheContextIsNull() throws Exception {
        CurrentUserContext.setForTests("viewer", List.of("USER"));
        when(typed.read(eq("p1"), eq("viewer"), isNull())).thenReturn(Optional.of(mapper.createObjectNode().put("postId", "p1")));
        mvc.perform(get("/api/posts/p1")).andExpect(status().isOk());
        verify(typed).read(eq("p1"), eq("viewer"), isNull());
    }

    @Test
    void failuresFromTheServiceKeepTheirStatusAndCode() throws Exception {
        CurrentUserContext.setForTests("viewer", List.of("USER"));
        when(typed.read("p1", "viewer", "page")).thenThrow(new PostPayloadFailure(403, "PERMISSION_DENIED", "Not a manager"));
        mvc.perform(get("/api/posts/p1").param("actingFanpageId", "page"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
    }

    @Test
    void aGuestWhoIsNotRefusedByTheTypedServiceNeverReachesLegacyPosts() throws Exception {
        when(typed.read(eq("p1"), isNull(), isNull())).thenReturn(Optional.empty());
        mvc.perform(get("/api/posts/p1")).andExpect(status().isUnauthorized());
        verify(service, never()).getVisiblePost(anyString(), anyString());
    }
}
