package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostAuthorDisplayNameClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PostAudienceRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import com.socialapp.post.repository.PostRepository;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlacePostsDisplayNameAndProposalImageTest {

    @Test
    void isProposalImage_delegatesTrimmedIdAndRejectsNullOrBlank() {
        PostRepository postRepository = mock(PostRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
        PostService service = new PostService(
                postRepository,
                kafka,
                mock(UserServiceClient.class),
                mock(FanpageAuthorizationClient.class));

        when(postRepository.existsProposalImage("media-1")).thenReturn(true);
        when(postRepository.existsProposalImage("media-2")).thenReturn(false);

        assertThat(service.isProposalImage(null)).isFalse();
        assertThat(service.isProposalImage("   ")).isFalse();
        assertThat(service.isProposalImage("  media-1  ")).isTrue();
        assertThat(service.isProposalImage("media-2")).isFalse();
        verify(postRepository).existsProposalImage("media-1");
        verify(postRepository).existsProposalImage("media-2");
    }

    @Test
    void listPlacePosts_enrichesFullAuthors_andNeverCallsOrLeaksForAnonymousReadOnly() {
        var audienceRepo = mock(PostAudienceRepository.class);
        var idempotencyRepo = mock(PostIdempotencyRepository.class);
        var postsRepo = mock(PlaceLinkedPostRepository.class);
        var mediaClient = mock(PostMediaClient.class);
        var accountClient = mock(PostAccountClient.class);
        var relClient = mock(PostRelationshipClient.class);
        var displayNameClient = mock(PostAuthorDisplayNameClient.class);
        var txTemplate = mock(TransactionTemplate.class);
        var mapper = new ObjectMapper();
        var clock = Clock.fixed(Instant.parse("2026-12-18T00:00:00Z"), ZoneOffset.UTC);

        var placeLinked = new PlaceLinkedPostService(
                postsRepo, mediaClient, accountClient, relClient, mapper, clock, txTemplate);
        var access = new PlaceLinkedPostAccess(relClient);
        placeLinked.setAccess(access);
        placeLinked.setAuthorDisplayNames(displayNameClient);
        var audienceService = new PostAudienceService(
                audienceRepo, idempotencyRepo, placeLinked, access, accountClient, mapper, clock);

        Map<String, Object> publicReview = reviewRow("post-pub", "author-pub", "PUBLIC", "place-1", "Cà phê thơm", 5);
        Map<String, Object> friendsReview = reviewRow("post-anon", "author-secret", "FRIENDS", "place-1", "Rất yên tĩnh", 4);

        when(audienceRepo.placeVisible("place-1")).thenReturn(true);
        when(audienceRepo.published("place-1")).thenReturn(List.of(publicReview, friendsReview));
        when(postsRepo.find("post-pub")).thenReturn(Optional.of(publicReview));
        when(postsRepo.mediaUrls("post-pub")).thenReturn(List.of());
        when(postsRepo.attributes("post-pub")).thenReturn(List.of());
        when(postsRepo.fanpageReplies("post-pub")).thenReturn(List.of());
        when(postsRepo.fanpageRepliesByReviewIds(List.of("post-anon"))).thenReturn(Map.of());
        when(displayNameClient.getDisplayNames("author-pub")).thenReturn(Map.of("author-pub", "Minh Thư"));

        var page = audienceService.listPlacePosts("place-1", null, null, 0, 20);

        assertThat(page.content()).hasSize(2);
        JsonNode fullItem = page.content().get(0);
        assertThat(fullItem.path("accessMode").asText()).isEqualTo("FULL");
        assertThat(fullItem.path("author").path("id").asText()).isEqualTo("author-pub");
        assertThat(fullItem.path("author").path("displayName").asText()).isEqualTo("Minh Thư");

        JsonNode anonItem = page.content().get(1);
        assertThat(anonItem.path("accessMode").asText()).isEqualTo("ANONYMOUS_READ_ONLY");
        assertThat(anonItem.path("author").isNull()).isTrue();
        assertThat(anonItem.path("authorDisplay").asText()).isEqualTo("Người dùng ẩn danh");
        assertThat(anonItem.toString()).doesNotContain("author-secret");

        verify(displayNameClient).getDisplayNames("author-pub");
        verify(displayNameClient, never()).getDisplayNames("author-secret");
    }

    @Test
    void listPlacePosts_failsSoftWhenUserServiceDisplayNamesThrows() {
        var audienceRepo = mock(PostAudienceRepository.class);
        var idempotencyRepo = mock(PostIdempotencyRepository.class);
        var postsRepo = mock(PlaceLinkedPostRepository.class);
        var mediaClient = mock(PostMediaClient.class);
        var accountClient = mock(PostAccountClient.class);
        var relClient = mock(PostRelationshipClient.class);
        var displayNameClient = mock(PostAuthorDisplayNameClient.class);
        var txTemplate = mock(TransactionTemplate.class);
        var mapper = new ObjectMapper();
        var clock = Clock.fixed(Instant.parse("2026-12-18T00:00:00Z"), ZoneOffset.UTC);

        var placeLinked = new PlaceLinkedPostService(
                postsRepo, mediaClient, accountClient, relClient, mapper, clock, txTemplate);
        var access = new PlaceLinkedPostAccess(relClient);
        placeLinked.setAccess(access);
        placeLinked.setAuthorDisplayNames(displayNameClient);
        var audienceService = new PostAudienceService(
                audienceRepo, idempotencyRepo, placeLinked, access, accountClient, mapper, clock);

        Map<String, Object> publicReview = reviewRow("post-pub", "author-pub", "PUBLIC", "place-1", "Ngon", 5);
        when(audienceRepo.placeVisible("place-1")).thenReturn(true);
        when(audienceRepo.published("place-1")).thenReturn(List.of(publicReview));
        when(postsRepo.find("post-pub")).thenReturn(Optional.of(publicReview));
        when(postsRepo.mediaUrls("post-pub")).thenReturn(List.of());
        when(postsRepo.attributes("post-pub")).thenReturn(List.of());
        when(postsRepo.fanpageReplies("post-pub")).thenReturn(List.of());
        when(displayNameClient.getDisplayNames(anyString())).thenThrow(new RuntimeException("user-service unavailable"));

        var page = audienceService.listPlacePosts("place-1", null, null, 0, 20);

        assertThat(page.content()).hasSize(1);
        JsonNode fullItem = page.content().get(0);
        assertThat(fullItem.path("author").path("id").asText()).isEqualTo("author-pub");
        assertThat(fullItem.path("author").has("displayName")).isFalse();
    }

    private static Map<String, Object> reviewRow(
            String id, String authorId, String privacy, String placeId, String content, int score) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", id);
        row.put("author_id", authorId);
        row.put("post_type", "REVIEW");
        row.put("privacy", privacy);
        row.put("place_id", placeId);
        row.put("publish_status", "PUBLISHED");
        row.put("published_at", Timestamp.from(Instant.parse("2026-12-17T10:00:00Z")));
        row.put("effective_edits", 0);
        row.put("effective_version", 1L);
        row.put("content", content);
        row.put("author_score", score);
        return row;
    }
}
