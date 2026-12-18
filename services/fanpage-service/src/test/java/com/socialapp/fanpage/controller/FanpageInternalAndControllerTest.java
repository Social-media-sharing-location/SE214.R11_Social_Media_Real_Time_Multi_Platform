package com.socialapp.fanpage.controller;

import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.PageFollower;
import com.socialapp.fanpage.service.FanpageService;
import io.swagger.v3.oas.annotations.Hidden;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FanpageInternalAndControllerTest {

    private FanpageService fanpageService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        fanpageService = mock(FanpageService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new FanpageController(fanpageService),
                        new InternalFanpageController(fanpageService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    @Test
    void allInternalControllersAreHiddenFromOpenApi() {
        assertThat(InternalFanpageController.class.isAnnotationPresent(Hidden.class)).isTrue();
        assertThat(InternalFanpageAuthorizationController.class.isAnnotationPresent(Hidden.class)).isTrue();
        assertThat(InternalFanpageAmenitiesController.class.isAnnotationPresent(Hidden.class)).isTrue();
        assertThat(InternalFanpageChatController.class.isAnnotationPresent(Hidden.class)).isTrue();
    }

    @Test
    void publicFollowersCapsPageSizeAt100() throws Exception {
        when(fanpageService.listFollowers(eq("page-1"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 100), 0));

        mvc.perform(get("/api/pages/page-1/followers").param("page", "0").param("size", "500"))
                .andExpect(status().isOk());

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(fanpageService).listFollowers(eq("page-1"), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(100);
    }

    @Test
    void internalFollowersAllowsFanoutSize1000() throws Exception {
        PageFollower f1 = PageFollower.builder().pageId("page-1").userId("u1").build();
        when(fanpageService.listFollowers(eq("page-1"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(f1), PageRequest.of(0, 1000), 1));

        mvc.perform(get("/internal/pages/page-1/followers").param("size", "1000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].userId").value("u1"));

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(fanpageService).listFollowers(eq("page-1"), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(1000);
    }

    @Test
    void patchAndDeletePageEndpointsDelegateToService() throws Exception {
        Fanpage updated = Fanpage.builder().id("page-1").name("New Name").ownerId("owner-1").build();
        when(fanpageService.updatePage(eq("page-1"), any())).thenReturn(updated);

        mvc.perform(patch("/api/pages/page-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"New Name\",\"description\":\"Updated\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("New Name"));

        mvc.perform(delete("/api/pages/page-1"))
                .andExpect(status().isOk());
        verify(fanpageService).deletePage("page-1");
    }
}
