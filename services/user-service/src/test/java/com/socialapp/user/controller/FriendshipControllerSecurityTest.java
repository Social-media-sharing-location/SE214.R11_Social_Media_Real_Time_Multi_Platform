package com.socialapp.user.controller;

import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.user.service.FollowService;
import com.socialapp.user.service.FriendshipService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FriendshipControllerSecurityTest {

    private FriendshipService friendshipService;
    private FollowService followService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        friendshipService = mock(FriendshipService.class);
        followService = mock(FollowService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new FriendshipController(friendshipService),
                        new InternalRelationshipController(friendshipService, followService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void publicFriendIds_selfAllowed() throws Exception {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        when(friendshipService.friendIds("user-1")).thenReturn(List.of("friend-1", "friend-2"));

        mvc.perform(get("/api/users/user-1/friend-ids"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("friend-1"))
                .andExpect(jsonPath("$[1]").value("friend-2"));
    }

    @Test
    void publicFriendIds_otherUserRejectedWith403() throws Exception {
        CurrentUserContext.setForTests("user-1", List.of("USER"));

        mvc.perform(get("/api/users/victim-2/friend-ids"))
                .andExpect(status().isForbidden());

        verify(friendshipService, never()).friendIds("victim-2");
    }

    @Test
    void publicFriendIds_unauthenticatedRejectedWith401() throws Exception {
        mvc.perform(get("/api/users/user-1/friend-ids"))
                .andExpect(status().isUnauthorized());

        verify(friendshipService, never()).friendIds("user-1");
    }

    @Test
    void internalFriendIds_returnsFriendIdsForServiceCallers() throws Exception {
        when(friendshipService.friendIds("user-9")).thenReturn(List.of("friend-a"));

        mvc.perform(get("/internal/users/user-9/friend-ids"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("friend-a"));
        assertThat(InternalRelationshipController.class.getAnnotation(io.swagger.v3.oas.annotations.Hidden.class))
                .isNotNull();
    }
}
