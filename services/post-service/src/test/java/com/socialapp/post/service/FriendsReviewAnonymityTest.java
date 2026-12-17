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
import com.socialapp.post.repository.PlaceScoreRepository;
import com.socialapp.post.repository.PostAudienceRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import com.socialapp.post.repository.PostRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.socialapp.post.service.ReviewRatingServiceTest.assertCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** FR-09 / BR-09 / PB-02: viewer classes for a FRIENDS REVIEW, the Place post list and the visibility upgrade. */
class FriendsReviewAnonymityTest {
    private static final String ANONYMOUS_JSON = "{\"postId\":\"review\",\"postType\":\"REVIEW\",\"visibility\":\"FRIENDS\","
            + "\"placeId\":\"place\",\"accessMode\":\"ANONYMOUS_READ_ONLY\",\"author\":null,"
            + "\"authorDisplay\":\"Người dùng ẩn danh\",\"content\":\"Nice\",\"publishStatus\":\"PUBLISHED\","
            + "\"permissions\":{\"canViewAuthor\":false,\"canReact\":false,\"canComment\":false,\"canRate\":false}}";

    private final PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
    private final ReviewRatingRepository ratingRows = mock(ReviewRatingRepository.class);
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final PlaceFanpageVerifier fanpages = mock(PlaceFanpageVerifier.class);
    private final PostAudienceRepository audience = mock(PostAudienceRepository.class);
    private final PostIdempotencyRepository idempotency = mock(PostIdempotencyRepository.class);
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private PlaceLinkedPostService service;
    private ReviewRatingService ratings;
    private PostAudienceService audienceService;

    @BeforeEach
    void setup() {
        var access = new PlaceLinkedPostAccess(relationships, fanpages);
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        service = new PlaceLinkedPostService(posts, mock(PostMediaClient.class), accounts, relationships, mapper, clock,
                mock(TransactionTemplate.class));
        service.setAccess(access);
        ratings = new ReviewRatingService(posts, ratingRows, mock(PlaceScoreRepository.class), idempotency, accounts,
                access, mapper, clock);
        audienceService = new PostAudienceService(audience, idempotency, service, access, accounts, mapper, clock);

        relate("friend", false, true);
        relate("follower", false, false);
        relate("stranger", false, false);
        relate("blocked", true, false);
        relate("page-admin", false, false);
        relate("blocked-admin", true, false);
        when(fanpages.isOfficialFanpageManager("page", "place", "blocked-admin")).thenReturn(true);
        when(fanpages.isOfficialFanpageManager("page", "place", "page-admin")).thenReturn(true);
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(posts.find("review")).thenReturn(Optional.of(PlaceLinkedPostReadTest.row("FRIENDS")));
        when(posts.interactive("place")).thenReturn(true);
        when(posts.mediaUrls("review")).thenReturn(List.of("/api/media/m1/content/photo.jpg"));
        when(posts.attributes("review")).thenReturn(List.of());
        when(idempotency.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(ratingRows.summary("review")).thenReturn(Optional.of(new ReviewRatingRepository.Summary(2, 0, null, 1)));
        when(audience.placeVisible("place")).thenReturn(true);
        when(audience.published("place")).thenReturn(List.of(PlaceLinkedPostReadTest.row("FRIENDS")));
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

    private List<JsonNode> list(String viewer) {
        return list(viewer, null);
    }

    private List<JsonNode> list(String viewer, String fanpage) {
        return audienceService.listPlacePosts("place", viewer, fanpage, 0, 20).content();
    }

    private static void assertFull(JsonNode post) {
        assertThat(post.path("accessMode").asText()).isEqualTo("FULL");
        assertThat(post.path("author").path("id").asText()).isEqualTo("author");
        assertThat(post.path("permissions").path("canViewAuthor").asBoolean()).isTrue();
    }

    @Test
    void authorSeesOwnFriendsReviewInFullDirectlyAndOnPlacePage() {
        assertFull(read("author"));
        assertFull(list("author").get(0));
        assertThat(read("author").path("permissions").path("canRate").asBoolean()).isFalse();
    }

    @Test
    void friendSeesAuthorAndCanInteract() {
        var post = list("friend").get(0);
        assertFull(post);
        assertThat(post.path("permissions").path("canRate").asBoolean()).isTrue();
        assertThat(post.path("permissions").path("canComment").asBoolean()).isTrue();
        assertFull(read("friend"));
    }

    @Test
    void followerStrangerAndGuestGetAnonymousReadOnlyOnlyOnThePlaceList() {
        for (String viewer : new String[]{"follower", "stranger", null}) {
            assertThat(list(viewer)).singleElement().satisfies(post -> assertThat(post.toString()).isEqualTo(ANONYMOUS_JSON));
            assertCode(() -> read(viewer), 404, "RESOURCE_NOT_FOUND");
        }
    }

    @Test
    void anonymousProjectionOmitsContentWhenThereIsNone() {
        var row = PlaceLinkedPostReadTest.row("FRIENDS");
        row.put("content", null);
        assertThat(audienceService.anonymous(row).has("content")).isFalse();
    }

    @Test
    void blockedViewerSeesNothing() {
        assertThat(list("blocked")).isEmpty();
        assertCode(() -> read("blocked"), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void verifiedOfficialFanpageContextSeesAuthorReadOnly() {
        var post = list("page-admin", "page").get(0);
        assertFull(post);
        assertThat(post.path("permissions").path("canReact").asBoolean()).isFalse();
        assertThat(post.path("permissions").path("canRate").asBoolean()).isFalse();
        assertFull(service.read("review", "page-admin", "page").orElseThrow());
        assertCode(() -> list("stranger", "page"), 403, "PERMISSION_DENIED");
        assertCode(() -> list(null, "page"), 401, "UNAUTHENTICATED");
        assertCode(() -> service.read("review", "stranger", "page"), 403, "PERMISSION_DENIED");
        // Without the context the same manager is an ordinary outsider.
        assertThat(list("page-admin").get(0).path("accessMode").asText()).isEqualTo("ANONYMOUS_READ_ONLY");
    }

    @Test
    void pagesAndTotalCountOnlyWhatTheViewerMaySeeWithOneRelationshipLookupPerAuthor() {
        var rows = new java.util.ArrayList<java.util.Map<String, Object>>();
        for (int i = 0; i < 20; i++) { // the 20 newest Posts are FRIENDS SHAREs a stranger may not see
            var share = PlaceLinkedPostReadTest.row("FRIENDS");
            share.put("id", "hidden-" + i);
            share.put("post_type", "SHARE");
            rows.add(share);
        }
        for (int i = 0; i < 5; i++) { // older FRIENDS REVIEWs are readable anonymously
            var review = PlaceLinkedPostReadTest.row("FRIENDS");
            review.put("id", "visible-" + i);
            rows.add(review);
        }
        when(audience.published("place")).thenReturn(rows);
        var first = audienceService.listPlacePosts("place", "stranger", null, 0, 20);
        assertThat(first.content()).hasSize(5);
        assertThat(first.totalElements()).isEqualTo(5);
        assertThat(first.last()).isTrue();
        assertThat(audienceService.listPlacePosts("place", "stranger", null, 1, 20).content()).isEmpty();
        verify(relationships, times(2)).get("author", "stranger"); // once per call, never once per Post
    }

    @Test
    void blockedFanpageManagerStillSeesNothingOfAFriendsReview() {
        assertThat(list("blocked-admin", "page")).isEmpty();
        assertCode(() -> service.read("review", "blocked-admin", "page"), 404, "RESOURCE_NOT_FOUND");
        assertCode(() -> ratings.reviewRating("review", "blocked-admin", "page"), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void fanpageContextDoesNotRevealAFriendsShareOfANonFriend() {
        var share = PlaceLinkedPostReadTest.row("FRIENDS");
        share.put("post_type", "SHARE");
        when(posts.find("review")).thenReturn(Optional.of(share));
        when(audience.published("place")).thenReturn(List.of(share));
        assertThat(list("page-admin", "page")).isEmpty();
        assertCode(() -> service.read("review", "page-admin", "page"), 404, "RESOURCE_NOT_FOUND");
    }

    @Test
    void fanpageContextNeverAnswers403ForAPostTheViewerMayNotSee() {
        // A non-manager sees "not found", exactly as for an id that does not exist, so 403 cannot confirm the post.
        var share = PlaceLinkedPostReadTest.row("FRIENDS");
        share.put("post_type", "SHARE");
        when(posts.find("review")).thenReturn(Optional.of(share));
        assertCode(() -> service.read("review", "stranger", "page"), 404, "RESOURCE_NOT_FOUND");

        var review = PlaceLinkedPostReadTest.row("FRIENDS");
        when(posts.find("review")).thenReturn(Optional.of(review));
        assertCode(() -> service.read("review", "blocked", "page"), 404, "RESOURCE_NOT_FOUND");
        assertCode(() -> ratings.reviewRating("review", "blocked", "page"), 404, "RESOURCE_NOT_FOUND");

        when(posts.find("missing")).thenReturn(Optional.empty());
        assertThat(service.read("missing", "stranger", "page")).isEmpty();
        // A visible post still asks fanpage-service and refuses a non-manager.
        assertCode(() -> service.read("review", "stranger", "page"), 403, "PERMISSION_DENIED");
    }

    @Test
    void guestWithFanpageContextGets401WhateverThePostIs() {
        var pending = PlaceLinkedPostReadTest.row("FRIENDS");
        pending.put("publish_status", "PENDING_PLACE");
        when(posts.find("pending")).thenReturn(Optional.of(pending));
        assertCode(() -> service.read("pending", null, "page"), 401, "UNAUTHENTICATED");
        assertCode(() -> service.read("review", null, "page"), 401, "UNAUTHENTICATED");
        assertCode(() -> service.read("missing", "", "page"), 401, "UNAUTHENTICATED");
        assertCode(() -> service.read("review", "stranger", " "), 403, "PERMISSION_DENIED");
        verify(posts, never()).find(anyString());
    }

    @Test
    void friendsShareStaysHiddenFromOutsiders() {
        var share = PlaceLinkedPostReadTest.row("FRIENDS");
        share.put("post_type", "SHARE");
        when(posts.find("review")).thenReturn(Optional.of(share));
        when(audience.published("place")).thenReturn(List.of(share));
        assertThat(list("stranger")).isEmpty();
        assertThat(list(null)).isEmpty();
        assertCode(() -> read("stranger"), 404, "RESOURCE_NOT_FOUND");
        assertFull(list("friend").get(0));
    }

    @Test
    void placeListValidatesPlaceAndPaging() {
        when(audience.placeVisible("gone")).thenReturn(false);
        assertCode(() -> audienceService.listPlacePosts("gone", null, null, 0, 20), 404, "PLACE_NOT_FOUND");
        assertCode(() -> audienceService.listPlacePosts("place", null, null, 0, 101), 400, "BAD_REQUEST");
        assertCode(() -> audienceService.listPlacePosts("place", null, null, -1, 20), 400, "BAD_REQUEST");
    }

    @Test
    void outsiderCannotRateFriendsReview() throws Exception {
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        assertCode(() -> rate(), 422, "REVIEW_NOT_RATEABLE");
        CurrentUserContext.setForTests("blocked", List.of("USER"));
        assertCode(() -> rate(), 404, "RESOURCE_NOT_FOUND");
        CurrentUserContext.setForTests("friend", List.of("USER"));
        rate();
        verify(ratingRows).upsert("review", "friend", 4, now);
        verify(ratingRows, never()).upsert(eq("review"), eq("stranger"), anyInt(), any());
    }

    private void rate() {
        try {
            ratings.putCommunityRating("review", mapper.readTree("{\"score\":4}"), "k");
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }

    // --- PATCH /api/posts/{id}/visibility ---

    private Map<String, Object> locked(String visibility, String status, long version) {
        var row = new HashMap<>(PlaceLinkedPostReadTest.row(visibility));
        row.put("publish_status", status);
        row.put("effective_version", version);
        row.put("record_status", "ACTIVE");
        row.put("business_status", "ACTIVE");
        return row;
    }

    private JsonNode patch(String body) {
        return patch(body, "key");
    }

    private JsonNode patch(String body, String key) {
        try {
            return audienceService.updateVisibility("review", mapper.readTree(body), key);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static final String TO_PUBLIC = "{\"visibility\":\"PUBLIC\",\"expectedVersion\":3}";

    @Test
    void ownerUpgradesFriendsToPublicAndGetsThePost() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        when(audience.lockTyped("review")).thenReturn(Optional.of(locked("FRIENDS", "PUBLISHED", 3)));
        var result = patch(TO_PUBLIC);
        verify(audience).upgradeVisibility("review", "PUBLIC", now);
        verify(idempotency).remember(eq("author"), eq(PostAudienceService.OPERATION), eq("key"), anyString(), eq(result.toString()));
        assertThat(result.path("postId").asText()).isEqualTo("review");
        assertThat(result.path("accessMode").asText()).isEqualTo("FULL");
        verify(posts, never()).enqueue(anyString(), anyString());
    }

    @Test
    void sameVisibilityIsIdempotentAndKeyReplayReturnsStoredResult() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        when(audience.lockTyped("review")).thenReturn(Optional.of(locked("PUBLIC", "PUBLISHED", 4)));
        var first = patch(TO_PUBLIC);
        verify(audience, never()).upgradeVisibility(anyString(), anyString(), any());
        var hash = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(idempotency).remember(anyString(), anyString(), anyString(), hash.capture(), anyString());
        when(idempotency.replay("author", PostAudienceService.OPERATION, "key"))
                .thenReturn(Optional.of(Map.of("request_hash", hash.getValue(), "body", first.toString())));
        assertThat(patch(TO_PUBLIC).toString()).isEqualTo(first.toString());
        assertCode(() -> patch("{\"visibility\":\"PUBLIC\",\"expectedVersion\":9}"), 409, "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void publicToFriendsIsRejected() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        when(audience.lockTyped("review")).thenReturn(Optional.of(locked("PUBLIC", "PUBLISHED", 3)));
        assertCode(() -> patch("{\"visibility\":\"FRIENDS\",\"expectedVersion\":3}"), 409, "VISIBILITY_DOWNGRADE_NOT_ALLOWED");
        verify(audience, never()).upgradeVisibility(anyString(), anyString(), any());
    }

    @Test
    void staleVersionIsConcurrentModification() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        when(audience.lockTyped("review")).thenReturn(Optional.of(locked("FRIENDS", "PUBLISHED", 4)));
        assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(() -> patch(TO_PUBLIC), PostPayloadFailure.class))
                .satisfies(failure -> {
                    assertThat(failure.status()).isEqualTo(409);
                    assertThat(failure.code()).isEqualTo("CONCURRENT_MODIFICATION");
                    assertThat(failure.details()).containsEntry("currentVersion", 4L);
                });
    }

    @Test
    void archivedPlaceIsNotFoundForAnUpgrade() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        var row = locked("FRIENDS", "PUBLISHED", 3);
        row.put("record_status", "ARCHIVED");
        when(audience.lockTyped("review")).thenReturn(Optional.of(row));
        assertCode(() -> patch(TO_PUBLIC), 404, "PLACE_NOT_FOUND");
    }

    @Test
    void closedPlaceBlocksUpgrade() {
        CurrentUserContext.setForTests("author", List.of("USER"));
        var row = locked("FRIENDS", "PUBLISHED", 3);
        row.put("business_status", "PERMANENTLY_CLOSED");
        when(audience.lockTyped("review")).thenReturn(Optional.of(row));
        assertCode(() -> patch(TO_PUBLIC), 409, "PLACE_CLOSED");
    }

    @Test
    void visibilityChangeIsOwnerOnlyAndValidated() {
        when(audience.lockTyped("review")).thenReturn(Optional.of(locked("FRIENDS", "PUBLISHED", 3)));
        assertCode(() -> patch(TO_PUBLIC), 401, "UNAUTHENTICATED");
        CurrentUserContext.setForTests("friend", List.of("USER"));
        assertCode(() -> patch(TO_PUBLIC), 403, "PERMISSION_DENIED");
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        assertCode(() -> patch(TO_PUBLIC), 404, "RESOURCE_NOT_FOUND");
        CurrentUserContext.setForTests("blocked", List.of("USER"));
        assertCode(() -> patch(TO_PUBLIC), 404, "RESOURCE_NOT_FOUND");
        CurrentUserContext.setForTests("author", List.of("USER"));
        assertCode(() -> patch(TO_PUBLIC, null), 400, "BAD_REQUEST");
        assertCode(() -> patch("{\"visibility\":\"PRIVATE\",\"expectedVersion\":3}"), 422, "INVALID_VISIBILITY");
        assertCode(() -> patch("{\"visibility\":\"PUBLIC\"}"), 422, "INVALID_POST_PAYLOAD");
        assertCode(() -> patch("{\"visibility\":\"PUBLIC\",\"expectedVersion\":0}"), 422, "INVALID_POST_PAYLOAD");
        assertCode(() -> patch("{\"visibility\":\"PUBLIC\",\"expectedVersion\":3,\"content\":\"x\"}"), 422, "INVALID_POST_PAYLOAD");
        when(audience.lockTyped("review")).thenReturn(Optional.of(locked("FRIENDS", "PENDING_PLACE", 3)));
        assertCode(() -> patch(TO_PUBLIC), 422, "INVALID_VISIBILITY");
        when(audience.lockTyped("review")).thenReturn(Optional.of(locked("FRIENDS", "DELETED", 3)));
        assertCode(() -> patch(TO_PUBLIC), 404, "RESOURCE_NOT_FOUND");
        when(audience.lockTyped("review")).thenReturn(Optional.empty());
        assertCode(() -> patch(TO_PUBLIC), 404, "RESOURCE_NOT_FOUND");
        verify(audience, never()).upgradeVisibility(anyString(), anyString(), any());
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

    @Test
    void listPlacePostsHoldsNoTransactionAndMemoizesRelationshipAndFanpageLookupsAcrossVisiblePage() throws Exception {
        var method = PostAudienceService.class.getMethod("listPlacePosts",
                String.class, String.class, String.class, int.class, int.class);
        assertThat(method.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)).isFalse();

        var rows = new java.util.ArrayList<Map<String, Object>>();
        for (int i = 0; i < 5; i++) {
            var pub = PlaceLinkedPostReadTest.row("PUBLIC");
            pub.put("id", "pub-" + i);
            rows.add(pub);
            when(posts.find("pub-" + i)).thenReturn(Optional.of(pub));
            when(posts.mediaUrls("pub-" + i)).thenReturn(List.of());
            when(posts.attributes("pub-" + i)).thenReturn(List.of());
            when(posts.fanpageReplies("pub-" + i)).thenReturn(List.of());
        }
        when(audience.published("place")).thenReturn(rows);

        var result = audienceService.listPlacePosts("place", "page-admin", "page", 0, 20);
        assertThat(result.content()).hasSize(5);
        verify(relationships, times(1)).get("author", "page-admin");
        verify(fanpages, times(1)).isOfficialFanpageManager("page", "place", "page-admin");
    }
}
