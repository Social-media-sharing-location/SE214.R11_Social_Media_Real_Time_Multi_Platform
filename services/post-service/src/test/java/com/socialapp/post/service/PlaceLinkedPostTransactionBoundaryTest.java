package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import feign.FeignException;
import feign.Request;
import feign.RequestTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Verifies TD-POST-01: Feign network I/O (accounts.get, media.get) runs strictly
 * outside the database transaction boundary in PlaceLinkedPostService.create().
 */
class PlaceLinkedPostTransactionBoundaryTest {

    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-24T00:00:00Z"), ZoneOffset.UTC);

    @AfterEach
    void clearContext() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void create_executesAccountAndMediaFeignCallsBeforeOpeningTransaction() throws Exception {
        PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
        PostMediaClient media = mock(PostMediaClient.class);
        PostAccountClient accounts = mock(PostAccountClient.class);
        PostRelationshipClient relationships = mock(PostRelationshipClient.class);
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);

        when(txTemplate.execute(any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            TransactionCallback<JsonNode> cb = (TransactionCallback<JsonNode>) inv.getArgument(0);
            return cb.doInTransaction(mock(TransactionStatus.class));
        });

        when(accounts.get("user-1"))
                .thenReturn(ApiResponse.success(new PostAccountClient.Account("user-1", "ACTIVE")));
        when(media.get("media-1"))
                .thenReturn(ApiResponse.success(new PostMediaClient.Media(
                        "media-1", "user-1", "/api/media/media-1/content/img.jpg", "image/jpeg")));
        when(posts.replay("user-1", "idem-1")).thenReturn(Optional.empty());
        when(posts.place("place-1")).thenReturn(Optional.of(Map.of(
                "record_status", "ACTIVE",
                "business_status", "ACTIVE",
                "primary_category_id", "cafe"
        )));

        PlaceLinkedPostService service = new PlaceLinkedPostService(
                posts, media, accounts, relationships, mapper, clock, txTemplate);

        CurrentUserContext.setForTests("user-1", List.of("USER"));
        JsonNode body = mapper.readTree("""
                {
                  "postType": "SHARE",
                  "placeId": "place-1",
                  "visibility": "PUBLIC",
                  "content": "Nice coffee",
                  "mediaIds": ["media-1"]
                }
                """);

        JsonNode created = service.create(body, "idem-1");
        assertThat(created.get("postType").asText()).isEqualTo("SHARE");

        InOrder order = inOrder(accounts, media, txTemplate, posts);
        order.verify(accounts).get("user-1");
        order.verify(posts).replay("user-1", "idem-1");
        order.verify(media).get("media-1");
        order.verify(txTemplate).execute(any());
        order.verify(posts).lock("create-post:user-1:idem-1");
        order.verify(posts).replay("user-1", "idem-1");
        order.verify(posts).insert(anyString(), anyString(), any(), any(), any());
    }

    @Test
    void create_mediaNotFound_neverOpensTransactionOrAcquiresDbLock() throws Exception {
        PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
        PostMediaClient media = mock(PostMediaClient.class);
        PostAccountClient accounts = mock(PostAccountClient.class);
        PostRelationshipClient relationships = mock(PostRelationshipClient.class);
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);

        when(accounts.get("user-1"))
                .thenReturn(ApiResponse.success(new PostAccountClient.Account("user-1", "ACTIVE")));
        Request req = Request.create(Request.HttpMethod.GET, "/internal/media/missing",
                Map.of(), null, new RequestTemplate());
        when(media.get("missing"))
                .thenThrow(new FeignException.NotFound("not found", req, new byte[0], Map.of()));

        PlaceLinkedPostService service = new PlaceLinkedPostService(
                posts, media, accounts, relationships, mapper, clock, txTemplate);

        CurrentUserContext.setForTests("user-1", List.of("USER"));
        JsonNode body = mapper.readTree("""
                {
                  "postType": "SHARE",
                  "placeId": "place-1",
                  "visibility": "PUBLIC",
                  "content": "Nice coffee",
                  "mediaIds": ["missing"]
                }
                """);

        assertThatThrownBy(() -> service.create(body, "idem-2"))
                .isInstanceOf(PostPayloadFailure.class);

        verify(txTemplate, never()).execute(any());
        verify(posts, never()).lock(anyString());
    }
}
