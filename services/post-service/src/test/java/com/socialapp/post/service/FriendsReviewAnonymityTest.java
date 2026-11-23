package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.enums.Privacy;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PostAudienceRepository;
import com.socialapp.post.repository.PostRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** FR-09 / BR-09: viewer classes for a FRIENDS REVIEW, and the one-way visibility upgrade. */
class FriendsReviewAnonymityTest {
    private static final String PUBLIC_MEDIA = "https://cdn.example/bucket/POST/author/uuid-photo.jpg";
    private static final String PROTECTED_MEDIA = "/api/media/m1/content/photo.jpg";

    private final PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
    private final ReviewRatingRepository ratingRows = mock(ReviewRatingRepository.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PlaceFanpageVerifier fanpages = mock(PlaceFanpageVerifier.class);
    private final PostAudienceRepository audience = mock(PostAudienceRepository.class);
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private PlaceLinkedPostService service;
    private ReviewRatingService ratings;
    private PostAudienceService audienceService;

    @BeforeEach
    void setup() {
        var access = new PlaceLinkedPostAccess(relationships, fanpages);
        service = new PlaceLinkedPostService(posts, mock(PostMediaClient.class), accounts, relationships, mapper,
                Clock.fixed(now, ZoneOffset.UTC));
        ratings = new ReviewRatingService(posts, ratingRows, accounts, access, Clock.fixed(now, ZoneOffset.UTC));
        service.setAccess(access);
        service.setRatings(ratings);
        audienceService = new PostAudienceService(audience, service, access, accounts, Clock.fixed(now, ZoneOffset.UTC));

        relate("friend", false, true);
        relate("follower", false, false);
        relate("stranger", false, false);
        relate("blocked", true, false);
        relate("page-admin", false, false);
        when(fanpages.managesVerifiedFanpageOf("place", "page-admin")).thenReturn(true);
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(posts.find("review")).thenReturn(Optional.of(PlaceLinkedPostReadTest.row("FRIENDS")));
        when(posts.interactive("place")).thenReturn(true);
        when(posts.mediaUrls("review")).thenReturn(List.of(PUBLIC_MEDIA, PROTECTED_MEDIA));
        when(posts.attributes("review")).thenReturn(List.of());
        when(ratingRows.summary("review")).thenReturn(ReviewRatingRepository.Summary.NONE);
        when(ratingRows.ratingOf(anyString(), anyString())).thenReturn(Optional.empty());
    }

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    private void relate(String viewer, boolean blocked, boolean friends) {
        when(relationships.get("author", viewer)).thenReturn(new PostRelationshipClient.Relationship(blocked, friends));
    }

    private JsonNode read(String viewer) {
        return service.read("review", viewer).orElseThrow();
    }

    private static void assertCode(Runnable call, int status, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
            assertThat(failure.status()).isEqualTo(status);
            assertThat(failure.code()).isEqualTo(code);
        });
    }

    private static void assertFull(JsonNode post) {
        assertThat(post.path("accessMode").asText()).isEqualTo("FULL");
        assertThat(post.path("author").path("id").asText()).isEqualTo("author");
        assertThat(post.path("permissions").path("canViewAuthor").asBoolean()).isTrue();
        assertThat(post.path("mediaUrls")).hasSize(2);
    }

    private static void assertAnonymous(JsonNode post) {
        assertThat(post.path("accessMode").asText()).isEqualTo("ANONYMOUS");
        assertThat(post.path("author")).isEqualTo(new ObjectMapper().createObjectNode().put("anonymous", true));
        assertThat(post.path("permissions").path("canViewAuthor").asBoolean()).isFalse();
        assertThat(post.path("permissions").path("canReact").asBoolean()).isFalse();
        assertThat(post.path("permissions").path("canComment").asBoolean()).isFalse();
        assertThat(post.path("permissions").path("canRate").asBoolean()).isFalse();
        assertThat(post.path("review").path("myRating").isNull()).isTrue();
        assertThat(post.path("mediaUrls")).extracting(JsonNode::asText).containsExactly(PROTECTED_MEDIA);
        assertThat(post.toString()).doesNotContain("\"author\":{\"id\"").doesNotContain("/author/");
    }

    @Test
    void authorSeesOwnFriendsReviewInFull() {
        var post = read("author");
        assertFull(post);
        assertThat(post.path("permissions").path("canRate").asBoolean()).isFalse();
    }

    @Test
    void friendSeesAuthorAndCanInteract() {
        var post = read("friend");
        assertFull(post);
        assertThat(post.path("permissions").path("canRate").asBoolean()).isTrue();
        assertThat(post.path("permissions").path("canComment").asBoolean()).isTrue();
    }

    @Test
    void followerOnlyStrangerAndAnonymousViewerGetReadOnlyAnonymousReview() {
        assertAnonymous(read("follower"));
        assertAnonymous(read("stranger"));
        assertAnonymous(read(null));
        assertAnonymous(read(" "));
    }

    @Test
    void blockedViewerGetsNotFound() {
        assertCode(() -> read("blocked"), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void verifiedFanpageManagerOfThePlaceSeesAuthor() {
        assertFull(read("page-admin"));
        when(fanpages.managesVerifiedFanpageOf("place", "page-admin")).thenReturn(false);
        assertAnonymous(read("page-admin"));
    }

    @Test
    void friendsShareStaysHiddenFromOutsiders() {
        var share = PlaceLinkedPostReadTest.row("FRIENDS");
        share.put("post_type", "SHARE");
        when(posts.find("review")).thenReturn(Optional.of(share));
        assertCode(() -> read("stranger"), 404, "RESOURCE_NOT_FOUND");
        assertCode(() -> read(null), 404, "RESOURCE_NOT_FOUND");
        assertFull(read("friend"));
    }

    @Test
    void outsiderCannotRateAnonymousReview() throws Exception {
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        assertCode(() -> rate(), 403, "READ_ONLY_ACCESS");
        CurrentUserContext.setForTests("blocked", List.of("USER"));
        assertCode(() -> rate(), 404, "RESOURCE_NOT_FOUND");
        CurrentUserContext.setForTests("friend", List.of("USER"));
        rate();
        verify(ratingRows).upsert("review", "friend", 4, now);
        verify(ratingRows, never()).upsert(eq("review"), eq("stranger"), anyInt(), any());
    }

    private void rate() {
        try {
            ratings.rate("review", mapper.readTree("{\"score\":4}"));
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void placeReviewListAnonymizesPerViewerAndDropsBlockedItems() {
        when(audience.placeVisible("place")).thenReturn(true);
        when(audience.publishedReviewIds("place", 20, 0)).thenReturn(List.of("review"));
        when(audience.countPublishedReviews("place")).thenReturn(1L);
        assertAnonymous(audienceService.placeReviews("place", "stranger", 0, 20).content().get(0));
        assertFull(audienceService.placeReviews("place", "friend", 0, 20).content().get(0));
        assertThat(audienceService.placeReviews("place", "blocked", 0, 20).content()).isEmpty();
        when(audience.placeVisible("gone")).thenReturn(false);
        assertCode(() -> audienceService.placeReviews("gone", null, 0, 20), 404, "PLACE_NOT_FOUND");
        assertCode(() -> audienceService.placeReviews("place", null, 0, 51), 400, "BAD_REQUEST");
    }

    private Map<String, Object> lockedRow(String visibility, String status) {
        var row = PlaceLinkedPostReadTest.row(visibility);
        row.put("publish_status", status);
        return row;
    }

    private Map<String, Object> changeVisibility(String target) {
        try {
            return audienceService.changeVisibility("review", mapper.readTree("{\"visibility\":\"" + target + "\"}"));
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void ownerMayUpgradeFriendsToPublicIdempotently() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        when(audience.lockTyped("review")).thenReturn(Optional.of(lockedRow("FRIENDS", "PUBLISHED")));
        assertThat(changeVisibility("PUBLIC")).containsEntry("visibility", "PUBLIC").containsEntry("changed", true);
        verify(audience).updateVisibility("review", "PUBLIC", now);

        when(audience.lockTyped("review")).thenReturn(Optional.of(lockedRow("PUBLIC", "PUBLISHED")));
        assertThat(changeVisibility("PUBLIC")).containsEntry("changed", false);
        verify(audience).updateVisibility(anyString(), anyString(), any());
        verify(posts, never()).enqueue(anyString(), anyString());
    }

    @Test
    void publicToFriendsIsRejected() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        when(audience.lockTyped("review")).thenReturn(Optional.of(lockedRow("PUBLIC", "PUBLISHED")));
        assertCode(() -> changeVisibility("FRIENDS"), 409, "VISIBILITY_DOWNGRADE_NOT_ALLOWED");
        verify(audience, never()).updateVisibility(anyString(), anyString(), any());
    }

    @Test
    void visibilityChangeIsOwnerOnlyAndValidated() throws Exception {
        when(audience.lockTyped("review")).thenReturn(Optional.of(lockedRow("FRIENDS", "PUBLISHED")));
        assertCode(() -> changeVisibility("PUBLIC"), 401, "UNAUTHENTICATED");
        CurrentUserContext.setForTests("friend", List.of("USER"));
        assertCode(() -> changeVisibility("PUBLIC"), 403, "PERMISSION_DENIED");
        CurrentUserContext.setForTests("blocked", List.of("USER"));
        assertCode(() -> changeVisibility("PUBLIC"), 404, "RESOURCE_NOT_FOUND");
        CurrentUserContext.setForTests("author", List.of("USER"));
        assertCode(() -> changeVisibility("PRIVATE"), 422, "INVALID_VISIBILITY");
        var extraField = mapper.readTree("{\"visibility\":\"PUBLIC\",\"x\":1}");
        assertCode(() -> audienceService.changeVisibility("review", extraField), 422, "INVALID_VISIBILITY");
        when(audience.lockTyped("review")).thenReturn(Optional.of(lockedRow("FRIENDS", "PENDING_PLACE")));
        assertCode(() -> changeVisibility("PUBLIC"), 409, "INVALID_POST_STATE");
        when(audience.lockTyped("review")).thenReturn(Optional.of(lockedRow("FRIENDS", "DELETED")));
        assertCode(() -> changeVisibility("PUBLIC"), 404, "RESOURCE_NOT_FOUND");
        when(audience.lockTyped("review")).thenReturn(Optional.empty());
        assertCode(() -> changeVisibility("PUBLIC"), 404, "RESOURCE_NOT_FOUND");
        verify(audience, never()).updateVisibility(anyString(), anyString(), any());
    }

    /** Feed (via /internal/posts/batch) and the author profile list use PostService.canView, which keeps FRIENDS out. */
    @Test
    void friendsReviewIsExcludedFromFeedAndProfileForNonFriends() {
        var postRepository = mock(PostRepository.class);
        var users = mock(UserServiceClient.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
        var legacy = new PostService(postRepository, kafka, users, mock(FanpageAuthorizationClient.class));
        org.springframework.test.util.ReflectionTestUtils.setField(legacy, "typedRelationships", relationships);
        var review = Post.builder().id("review").authorId("author").privacy(Privacy.FRIENDS).build();
        when(postRepository.findByIdIn(List.of("review"))).thenReturn(List.of(review));
        when(postRepository.isPlaceLinked("review")).thenReturn(true);
        when(users.getFriendIds("author")).thenReturn(List.of("friend"));
        var page = PageRequest.of(0, 20);
        when(postRepository.findByAuthorId("author", page)).thenReturn(new PageImpl<>(List.of(review), page, 1));

        assertThat(legacy.getVisiblePostsByIds(List.of("review"), "follower")).isEmpty();
        assertThat(legacy.getVisiblePostsByIds(List.of("review"), null)).isEmpty();
        assertThat(legacy.getVisiblePostsByIds(List.of("review"), "friend")).containsExactly(review);
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        assertThat(legacy.getPostsByAuthor("author", page).getContent()).isEmpty();
        CurrentUserContext.setForTests("friend", List.of("USER"));
        assertThat(legacy.getPostsByAuthor("author", page).getContent()).containsExactly(review);
    }
}
