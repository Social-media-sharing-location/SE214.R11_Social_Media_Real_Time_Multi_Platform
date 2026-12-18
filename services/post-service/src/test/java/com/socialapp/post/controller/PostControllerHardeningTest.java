package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.enums.Privacy;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.dto.FanpageReviewReplyResponse;
import com.socialapp.post.dto.PostView;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.service.PlaceLinkedPostService;
import com.socialapp.post.service.PostService;
import io.swagger.v3.oas.annotations.Hidden;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PostControllerHardeningTest {

    private final PostService postService = mock(PostService.class);
    private final PlaceLinkedPostService placeLinkedPosts = mock(PlaceLinkedPostService.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new PostController(postService, mapper, placeLinkedPosts),
                    new InternalPostAccessController(postService))
            .setControllerAdvice(new GlobalExceptionHandler(), new PostPayloadExceptionHandler())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
            .build();

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void batchAndAuthorEndpointsSerializeFullTypedProjectionAndLegacyFields_234() throws Exception {
        CurrentUserContext.setForTests("viewer-1", List.of("USER"));
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        Post raw = Post.builder()
                .id("rev-1").authorId("author-1").content("Great place").privacy(Privacy.PUBLIC)
                .mediaUrls(List.of("/api/media/m1/content/media.jpg"))
                .reactionCount(5).commentCount(2).createdAt(now).updatedAt(now)
                .build();
        var reply = new FanpageReviewReplyResponse(
                "rep-1", "rev-1", "place-1", "fp-1", "Cafe Official", true, "Thank you!", now, now);
        PostView reviewView = PostView.fromTyped(
                raw, "REVIEW", "place-1", null, "PUBLISHED", now, 2L, 1, "Minh Anh",
                new PostView.PermissionsView(true, true, true, true, false),
                new PostView.ReviewView(5, List.of(new PostView.ReviewAttributeView("coffee", 5))),
                List.of(reply));

        when(postService.getVisiblePostViewsByIds(List.of("rev-1"), "viewer-1")).thenReturn(List.of(reviewView));
        when(postService.getPostViewsByAuthor(eq("author-1"), any()))
                .thenReturn(new PageImpl<>(List.of(reviewView), PageRequest.of(0, 20), 1));

        for (String url : List.of("/api/posts/batch?ids=rev-1", "/internal/posts/batch?ids=rev-1&viewerId=viewer-1")) {
            mvc.perform(get(url))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].id").value("rev-1"))
                    .andExpect(jsonPath("$.data[0].authorId").value("author-1"))
                    .andExpect(jsonPath("$.data[0].reactionCount").value(5))
                    .andExpect(jsonPath("$.data[0].commentCount").value(2))
                    .andExpect(jsonPath("$.data[0].postType").value("REVIEW"))
                    .andExpect(jsonPath("$.data[0].placeId").value("place-1"))
                    .andExpect(jsonPath("$.data[0].publishStatus").value("PUBLISHED"))
                    .andExpect(jsonPath("$.data[0].version").value(2))
                    .andExpect(jsonPath("$.data[0].editCount").value(1))
                    .andExpect(jsonPath("$.data[0].author.id").value("author-1"))
                    .andExpect(jsonPath("$.data[0].author.displayName").value("Minh Anh"))
                    .andExpect(jsonPath("$.data[0].review.authorScore").value(5))
                    .andExpect(jsonPath("$.data[0].review.attributes[0].attributeId").value("coffee"))
                    .andExpect(jsonPath("$.data[0].fanpageReplies[0].fanpageId").value("fp-1"))
                    .andExpect(jsonPath("$.data[0].permissions.canRate").value(true));
        }

        mvc.perform(get("/api/posts/author/author-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].postType").value("REVIEW"))
                .andExpect(jsonPath("$.data.content[0].placeId").value("place-1"))
                .andExpect(jsonPath("$.data.content[0].review.authorScore").value(5))
                .andExpect(jsonPath("$.data.content[0].author.displayName").value("Minh Anh"));
    }

    @Test
    void postControllerValidatesPaginationBounds_230() throws Exception {
        mvc.perform(get("/api/posts/search").param("q", "coffee").param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/posts/search").param("q", "coffee").param("size", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/posts/search").param("q", "coffee").param("size", "101")).andExpect(status().isBadRequest());
        for (String path : List.of("/api/posts/author/u1", "/api/posts/page/p1")) {
            mvc.perform(get(path).param("page", "-1")).andExpect(status().isBadRequest());
            mvc.perform(get(path).param("size", "0")).andExpect(status().isBadRequest());
            mvc.perform(get(path).param("size", "101")).andExpect(status().isBadRequest());
        }
    }

    @Test
    void putOnUnreadableTypedPostReturnsUniform404_230() throws Exception {
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        when(placeLinkedPosts.isTyped("secret-review")).thenReturn(true);
        when(placeLinkedPosts.postType("secret-review")).thenReturn("REVIEW");
        when(placeLinkedPosts.canActorReadTypedPost("secret-review", "stranger")).thenReturn(false);

        mvc.perform(put("/api/posts/secret-review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"probe\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void patchReviewOnUnreadableFriendsOrBlockedOrPendingReviewReturnsUniform404_230() throws Exception {
        PlaceLinkedPostRepository repo = mock(PlaceLinkedPostRepository.class);
        PostAccountClient accounts = mock(PostAccountClient.class);
        PostRelationshipClient relationships = mock(PostRelationshipClient.class);
        PlaceLinkedPostService realService = new PlaceLinkedPostService(
                repo, mock(PostMediaClient.class), accounts, relationships, mapper,
                Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC), mock(TransactionTemplate.class));
        MockMvc reviewMvc = MockMvcBuilders.standaloneSetup(new ReviewController(realService))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler())
                .build();

        CurrentUserContext.setForTests("stranger", List.of("USER"));
        when(accounts.get("stranger")).thenReturn(ApiResponse.success(new PostAccountClient.Account("stranger", "ACTIVE")));
        when(repo.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(relationships.get("author", "stranger")).thenReturn(new PostRelationshipClient.Relationship(false, false));

        Map<String, Object> friendsRow = new HashMap<>();
        friendsRow.put("id", "rev-friends");
        friendsRow.put("post_type", "REVIEW");
        friendsRow.put("author_id", "author");
        friendsRow.put("publish_status", "PUBLISHED");
        friendsRow.put("privacy", "FRIENDS");
        friendsRow.put("place_id", "place-1");
        when(repo.findForUpdate("rev-friends")).thenReturn(Optional.of(friendsRow));

        reviewMvc.perform(patch("/api/reviews/rev-friends")
                        .header("Idempotency-Key", "k-stranger")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"content\":\"probe\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // Blocked user on PUBLIC review -> uniform 404
        Map<String, Object> publicRow = new HashMap<>(friendsRow);
        publicRow.put("id", "rev-public");
        publicRow.put("privacy", "PUBLIC");
        when(repo.findForUpdate("rev-public")).thenReturn(Optional.of(publicRow));
        when(relationships.get("author", "stranger")).thenReturn(new PostRelationshipClient.Relationship(true, false));

        reviewMvc.perform(patch("/api/reviews/rev-public")
                        .header("Idempotency-Key", "k-blocked")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"content\":\"probe\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // Non-owner on PENDING_PLACE review -> uniform 404
        Map<String, Object> pendingRow = new HashMap<>(publicRow);
        pendingRow.put("id", "rev-pending");
        pendingRow.put("publish_status", "PENDING_PLACE");
        when(repo.findForUpdate("rev-pending")).thenReturn(Optional.of(pendingRow));

        reviewMvc.perform(patch("/api/reviews/rev-pending")
                        .header("Idempotency-Key", "k-pending")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"content\":\"probe\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void internalControllersAreHiddenFromOpenApiAndUserServiceClientUsesInternalFriendIds() throws Exception {
        for (Class<?> controller : List.of(
                InternalPostAccessController.class,
                InternalPlaceRecommendationController.class,
                InternalPlaceReviewController.class,
                InternalReviewTasteController.class)) {
            assertThat(controller.isAnnotationPresent(Hidden.class))
                    .as("%s must be @Hidden", controller.getSimpleName())
                    .isTrue();
        }
        GetMapping mapping = UserServiceClient.class.getMethod("getFriendIds", String.class).getAnnotation(GetMapping.class);
        assertThat(mapping).isNotNull();
        assertThat(mapping.value()).containsExactly("/internal/users/{id}/friend-ids");
    }
}
