package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.controller.PostController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.controller.ReviewController;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-60 regression tests for Place closure rules (FR-21, BR-37, BR-40, AT-23, AT-49)
 * exercising PlaceLinkedPostService and HTTP controllers without requiring external Postgres.
 */
class PlaceClosureRulesTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final Instant now = Instant.parse("2026-11-24T00:00:00Z");

    private PlaceLinkedPostRepository repository;
    private PostMediaClient media;
    private PostAccountClient accounts;
    private PostRelationshipClient relationships;
    private PlaceLinkedPostService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        repository = mock(PlaceLinkedPostRepository.class);
        media = mock(PostMediaClient.class);
        accounts = mock(PostAccountClient.class);
        relationships = mock(PostRelationshipClient.class);
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);
        when(txTemplate.execute(any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            TransactionCallback<JsonNode> cb = (TransactionCallback<JsonNode>) inv.getArgument(0);
            return cb.doInTransaction(mock(TransactionStatus.class));
        });
        service = new PlaceLinkedPostService(repository, media, accounts, relationships, mapper,
                Clock.fixed(now, ZoneOffset.UTC), txTemplate);
        mvc = MockMvcBuilders.standaloneSetup(
                        new PostController(mock(PostService.class), mapper, service),
                        new ReviewController(service))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler())
                .build();

        when(accounts.get(anyString())).thenAnswer(inv ->
                ApiResponse.success(new PostAccountClient.Account(inv.getArgument(0), "ACTIVE")));
        when(repository.replay(anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.lastReview(anyString(), anyString())).thenReturn(Optional.empty());
        CurrentUserContext.setForTests("actor", List.of("USER"));
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @ParameterizedTest
    @CsvSource({
            "ACTIVE,SHARE,true",
            "ACTIVE,REVIEW,true",
            "TEMPORARILY_CLOSED,SHARE,true",
            "TEMPORARILY_CLOSED,REVIEW,false",
            "PERMANENTLY_CLOSED,SHARE,false",
            "PERMANENTLY_CLOSED,REVIEW,false",
            "RELOCATED,SHARE,false",
            "RELOCATED,REVIEW,false"
    })
    void createPost_followsPlaceBusinessStatusDecisionTable(String businessStatus, String postType, boolean allowed) throws Exception {
        when(repository.place("place-1")).thenReturn(Optional.of(placeRow("ACTIVE", businessStatus)));
        String payload = postPayload(postType, "PUBLIC");

        if (allowed) {
            mvc.perform(post("/api/posts")
                            .header("Idempotency-Key", "k-" + businessStatus + "-" + postType)
                            .contentType("application/json")
                            .content(payload))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.postType").value(postType))
                    .andExpect(jsonPath("$.data.publishStatus").value("PUBLISHED"));
            verify(repository).insert(anyString(), anyString(), any(JsonNode.class), any(), any(Instant.class));
        } else {
            mvc.perform(post("/api/posts")
                            .header("Idempotency-Key", "k-" + businessStatus + "-" + postType)
                            .contentType("application/json")
                            .content(payload))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PLACE_CLOSED"))
                    .andExpect(jsonPath("$.details.businessStatus").value(businessStatus));
            verify(repository, never()).insert(anyString(), anyString(), any(JsonNode.class), any(), any(Instant.class));
            verify(repository, never()).remember(anyString(), anyString(), anyString(), anyString());
            verify(repository, never()).enqueue(anyString(), anyString());
        }
    }

    @ParameterizedTest
    @CsvSource({"ARCHIVED", "MERGED"})
    void createPost_nonActiveRecordStatus_returnsPlaceNotFoundWithoutWrite(String recordStatus) throws Exception {
        when(repository.place("place-1")).thenReturn(Optional.of(placeRow(recordStatus, "ACTIVE")));

        mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "k-" + recordStatus)
                        .contentType("application/json")
                        .content(postPayload("SHARE", "PUBLIC")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PLACE_NOT_FOUND"));

        verify(repository, never()).insert(anyString(), anyString(), any(JsonNode.class), any(), any(Instant.class));
    }

    @ParameterizedTest
    @CsvSource({"PERMANENTLY_CLOSED", "TEMPORARILY_CLOSED", "RELOCATED"})
    void patchReview_nonActiveBusinessStatus_returnsPlaceClosedWithoutMutation(String businessStatus) throws Exception {
        when(repository.findForUpdate("review-1")).thenReturn(Optional.of(publishedRow("review-1", "REVIEW", "FRIENDS")));
        when(repository.place("place-1")).thenReturn(Optional.of(placeRow("ACTIVE", businessStatus)));

        mvc.perform(patch("/api/reviews/review-1")
                        .header("Idempotency-Key", "edit-" + businessStatus)
                        .contentType("application/json")
                        .content("{\"expectedVersion\":1,\"content\":\"Edited\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"))
                .andExpect(jsonPath("$.details.businessStatus").value(businessStatus));

        verify(repository, never()).updateReviewData(anyString(), anyInt(), anyLong());
        verify(repository, never()).updatePostContent(anyString(), anyString(), any(Instant.class));
        verify(repository, never()).recordRevision(anyString(), anyInt(), anyString(), anyString(), any(Instant.class));
    }

    @Test
    void putTypedShareAtClosedPlace_isRejectedWithUseTypedPatchWithoutMutation() throws Exception {
        when(repository.isTyped("share-1")).thenReturn(true);
        when(repository.postType("share-1")).thenReturn(Optional.of("SHARE"));
        when(repository.find("share-1")).thenReturn(Optional.of(publishedRow("share-1", "SHARE", "PUBLIC")));

        mvc.perform(put("/api/posts/share-1")
                        .contentType("application/json")
                        .content("{\"content\":\"Edited share\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USE_TYPED_PATCH"));

        verify(repository, never()).updatePostContent(anyString(), anyString(), any(Instant.class));
    }

    @Test
    void readHistory_permanentlyClosedPlace_respectsPrivacyAndDisablesInteractivePermissions() throws Exception {
        Map<String, Object> friendsReview = publishedRow("review-1", "REVIEW", "FRIENDS");
        Map<String, Object> publicShare = publishedRow("share-1", "SHARE", "PUBLIC");
        when(repository.find("review-1")).thenReturn(Optional.of(friendsReview));
        when(repository.find("share-1")).thenReturn(Optional.of(publicShare));
        when(repository.mediaUrls(anyString())).thenReturn(List.of());
        when(repository.attributes("review-1")).thenReturn(List.of());
        // PERMANENTLY_CLOSED -> interactive(placeId) returns false
        when(repository.interactive("place-1")).thenReturn(false);

        // Author reads own FRIENDS review -> readable, interactions disabled
        mvc.perform(get("/api/posts/review-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.postType").value("REVIEW"))
                .andExpect(jsonPath("$.data.review.authorScore").value(5))
                .andExpect(jsonPath("$.data.permissions.canComment").value(false))
                .andExpect(jsonPath("$.data.permissions.canReact").value(false))
                .andExpect(jsonPath("$.data.permissions.canRate").value(false));

        // Friend reads FRIENDS review -> readable, interactions disabled
        CurrentUserContext.setForTests("friend-1", List.of("USER"));
        when(relationships.get("actor", "friend-1")).thenReturn(new PostRelationshipClient.Relationship(false, true));
        mvc.perform(get("/api/posts/review-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissions.canComment").value(false))
                .andExpect(jsonPath("$.data.permissions.canReact").value(false));

        // Stranger and guest must NOT read FRIENDS review (no privacy leak)
        CurrentUserContext.setForTests("stranger-1", List.of("USER"));
        when(relationships.get("actor", "stranger-1")).thenReturn(new PostRelationshipClient.Relationship(false, false));
        mvc.perform(get("/api/posts/review-1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        CurrentUserContext.clearForTests();
        mvc.perform(get("/api/posts/review-1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // Guest CAN read PUBLIC share history with interactions disabled
        mvc.perform(get("/api/posts/share-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.postType").value("SHARE"))
                .andExpect(jsonPath("$.data.permissions.canComment").value(false))
                .andExpect(jsonPath("$.data.permissions.canReact").value(false));

        // Blocked viewer cannot read even PUBLIC share
        CurrentUserContext.setForTests("blocked-1", List.of("USER"));
        when(relationships.get("actor", "blocked-1")).thenReturn(new PostRelationshipClient.Relationship(true, false));
        assertThatThrownBy(() -> service.read("share-1", "blocked-1"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, f -> assertThat(f.code()).isEqualTo("RESOURCE_NOT_FOUND"));
    }

    private String postPayload(String postType, String visibility) {
        return "{\"postType\":\"" + postType + "\",\"visibility\":\"" + visibility + "\",\"placeId\":\"place-1\",\"content\":\"Hello\""
                + ("REVIEW".equals(postType) ? ",\"review\":{\"authorScore\":5}" : "") + "}";
    }

    private Map<String, Object> placeRow(String recordStatus, String businessStatus) {
        return Map.of(
                "id", "place-1",
                "record_status", recordStatus,
                "business_status", businessStatus,
                "primary_category_id", "cafe");
    }

    private Map<String, Object> publishedRow(String id, String postType, String privacy) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("author_id", "actor");
        row.put("post_type", postType);
        row.put("privacy", privacy);
        row.put("place_id", "place-1");
        row.put("place_proposal_id", null);
        row.put("publish_status", "PUBLISHED");
        row.put("published_at", Timestamp.from(now));
        row.put("content", "Historical content");
        row.put("effective_edits", 0);
        row.put("effective_version", 1L);
        row.put("review_version", 1L);
        row.put("author_score", "REVIEW".equals(postType) ? 5 : null);
        return row;
    }
}
