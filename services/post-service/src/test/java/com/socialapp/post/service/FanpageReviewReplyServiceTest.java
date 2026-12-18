package com.socialapp.post.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.controller.FanpageReviewReplyController;
import com.socialapp.post.controller.PostAudienceController;
import com.socialapp.post.controller.PostController;
import com.socialapp.post.controller.PostPayloadExceptionHandler;
import com.socialapp.post.controller.ReviewController;
import com.socialapp.post.controller.ReviewRatingController;
import com.socialapp.post.dto.FanpageReviewReplyResponse;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.FanpageReviewReplyRepository;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import com.socialapp.post.repository.PostAudienceRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import com.socialapp.post.repository.PostRepository;
import com.socialapp.post.repository.ReviewRatingRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-42 unit & MockMvc test suite covering Official Fanpage REVIEW replies,
 * branch-scoped authorization (AT-09, AT-33, AT-34), and Fanpage vs personal identity separation (AT-48).
 */
class FanpageReviewReplyServiceTest {

    private static final String PRIVATE_MEDIA_URL = "/api/media/priv-m1/content/secret-photo.jpg";
    private final Instant now = Instant.parse("2026-11-27T02:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private final List<FanpageReviewReplyResponse> storedReplies = new ArrayList<>();
    private final Map<String, Map<String, Object>> idempotencyStore = new LinkedHashMap<>();

    private FanpageReviewReplyRepository replyRepo;
    private PlaceLinkedPostRepository postRepo;
    private PostAudienceRepository audienceRepo;
    private PostRepository jpaPostRepo;
    private PostRelationshipClient relationships;
    private FanpageAuthorizationClient fanpages;
    private MockMvc mvc;
    private Map<String, Object> reviewRow;

    @BeforeEach
    void setUp() {
        replyRepo = mock(FanpageReviewReplyRepository.class);
        postRepo = mock(PlaceLinkedPostRepository.class);
        audienceRepo = mock(PostAudienceRepository.class);
        jpaPostRepo = mock(PostRepository.class);
        relationships = mock(PostRelationshipClient.class);
        fanpages = mock(FanpageAuthorizationClient.class);
        PostAccountClient accounts = mock(PostAccountClient.class);
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);

        when(accounts.get(anyString())).thenAnswer(inv ->
                ApiResponse.success(new PostAccountClient.Account(inv.getArgument(0), "ACTIVE")));

        reviewRow = new HashMap<>();
        reviewRow.put("id", "rev-1");
        reviewRow.put("author_id", "author-u");
        reviewRow.put("privacy", "FRIENDS");
        reviewRow.put("post_type", "REVIEW");
        reviewRow.put("publish_status", "PUBLISHED");
        reviewRow.put("place_id", "place-x");
        reviewRow.put("published_at", Timestamp.from(now));
        reviewRow.put("content", "Cà phê đậm vị");
        reviewRow.put("author_score", 4);
        reviewRow.put("effective_edits", 0);
        reviewRow.put("effective_version", 1L);
        reviewRow.put("review_version", 1L);
        reviewRow.put("business_status", "ACTIVE");
        reviewRow.put("record_status", "ACTIVE");

        when(replyRepo.findReviewWithPlace("rev-1")).thenAnswer(inv -> Optional.of(new HashMap<>(reviewRow)));
        when(replyRepo.replay(anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String k = inv.getArgument(0) + "|" + inv.getArgument(1) + "|" + inv.getArgument(2);
            return Optional.ofNullable(idempotencyStore.get(k));
        });
        doAnswer(inv -> {
            String k = inv.getArgument(0) + "|" + inv.getArgument(1) + "|" + inv.getArgument(2);
            idempotencyStore.put(k, Map.of("request_hash", inv.getArgument(4), "body", inv.getArgument(5)));
            return null;
        }).when(replyRepo).remember(anyString(), anyString(), anyString(), anyInt(), anyString(), anyString());
        doAnswer(inv -> {
            storedReplies.add(new FanpageReviewReplyResponse(
                    inv.getArgument(0),
                    inv.getArgument(1),
                    inv.getArgument(2),
                    inv.getArgument(3),
                    inv.getArgument(4),
                    true,
                    inv.getArgument(6),
                    inv.getArgument(7),
                    inv.getArgument(7)
            ));
            return null;
        }).when(replyRepo).insert(anyString(), anyString(), anyString(), anyString(), any(), anyString(), anyString(), any());
        when(replyRepo.listByReviewId("rev-1")).thenAnswer(inv -> List.copyOf(storedReplies));

        when(postRepo.find("rev-1")).thenAnswer(inv -> Optional.of(new HashMap<>(reviewRow)));
        when(postRepo.findForUpdate("rev-1")).thenAnswer(inv -> Optional.of(new HashMap<>(reviewRow)));
        when(postRepo.isTyped("rev-1")).thenReturn(true);
        when(postRepo.postType("rev-1")).thenReturn(Optional.of("REVIEW"));
        when(postRepo.postAuthor("rev-1")).thenReturn(Optional.of("author-u"));
        when(postRepo.interactive("place-x")).thenAnswer(inv ->
                "ACTIVE".equals(reviewRow.get("record_status"))
                        && ("ACTIVE".equals(reviewRow.get("business_status"))
                        || "TEMPORARILY_CLOSED".equals(reviewRow.get("business_status"))));
        when(postRepo.mediaUrls("rev-1")).thenReturn(List.of(PRIVATE_MEDIA_URL));
        when(postRepo.attributes("rev-1")).thenReturn(List.of());
        when(postRepo.fanpageReplies("rev-1")).thenAnswer(inv -> List.copyOf(storedReplies));
        when(postRepo.fanpageRepliesByReviewIds(anyList())).thenAnswer(inv ->
                storedReplies.isEmpty() ? Map.of() : Map.of("rev-1", List.copyOf(storedReplies)));

        when(audienceRepo.placeVisible("place-x")).thenReturn(true);
        when(audienceRepo.published("place-x")).thenAnswer(inv -> List.of(new HashMap<>(reviewRow)));
        when(jpaPostRepo.findById("rev-1")).thenReturn(Optional.of(
                Post.builder().id("rev-1").authorId("author-u").build()));

        when(relationships.get(anyString(), anyString())).thenReturn(new PostRelationshipClient.Relationship(false, false));
        when(relationships.get("author-u", "friend-u")).thenReturn(new PostRelationshipClient.Relationship(false, true));
        when(relationships.get("author-u", "blocked-u")).thenReturn(new PostRelationshipClient.Relationship(true, false));

        when(fanpages.isOfficialFanpage("fanpage-a", "place-x")).thenReturn(true);
        when(fanpages.canManagePosts("fanpage-a", "mgr-a")).thenReturn(true);
        when(fanpages.getPlaceAccess("fanpage-a", "place-x", "mgr-a"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(true, true, "Cafe X Official"));
        when(fanpages.getPlaceAccess("fanpage-b", "place-x", "mgr-b"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(false, true, null));
        when(fanpages.getPlaceAccess("fanpage-a", "place-x", "outsider-u"))
                .thenReturn(new FanpageAuthorizationClient.FanpagePlaceAccess(true, false, "Cafe X Official"));
        when(fanpages.getPlaceAccess("fanpage-down", "place-x", "mgr-a"))
                .thenThrow(new RuntimeException("upstream timeout"));

        PlaceFanpageVerifier verifier = new PlaceFanpageVerifier(fanpages);
        PlaceLinkedPostAccess access = new PlaceLinkedPostAccess(relationships, verifier);
        PlaceLinkedPostService placePosts = new PlaceLinkedPostService(
                postRepo, mock(PostMediaClient.class), accounts, relationships, mapper, clock, mock(TransactionTemplate.class));
        placePosts.setAccess(access);
        PostAudienceService audienceService = new PostAudienceService(
                audienceRepo, mock(PostIdempotencyRepository.class), placePosts, access, accounts, mapper, clock);
        ReviewRatingService ratingService = new ReviewRatingService(
                postRepo, mock(ReviewRatingRepository.class), mock(PlaceScoreRepository.class),
                mock(PostIdempotencyRepository.class), accounts, access, mapper, clock);
        FanpageReviewReplyService replyService = new FanpageReviewReplyService(
                replyRepo, fanpages, accounts, relationships, mapper, clock);
        PostService postService = new PostService(jpaPostRepo, null, null, fanpages);

        mvc = MockMvcBuilders.standaloneSetup(
                        new FanpageReviewReplyController(replyService),
                        new PostAudienceController(audienceService),
                        new PostController(postService, mapper, placePosts),
                        new ReviewController(placePosts),
                        new ReviewRatingController(ratingService))
                .setControllerAdvice(new PostPayloadExceptionHandler(), new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void officialFanpageReplyAuthorizationPrivacyProjectionAndClosureGuard() throws Exception {
        // Wrong branch Fanpage B rejected -> 403 PERMISSION_DENIED
        CurrentUserContext.setForTests("mgr-b", List.of("USER"));
        mvc.perform(post("/api/reviews/rev-1/fanpage-reply")
                        .header("Idempotency-Key", "k-wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"fanpage-b\",\"content\":\"Wrong branch\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Non-manager spoofing fanpage-a rejected -> 403 PERMISSION_DENIED
        CurrentUserContext.setForTests("outsider-u", List.of("USER"));
        mvc.perform(post("/api/reviews/rev-1/fanpage-reply")
                        .header("Idempotency-Key", "k-spoof")
                        .header("X-Fanpage-Id", "fanpage-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Spoof\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Upstream outage -> 503 SERVICE_UNAVAILABLE (fail-closed, zero writes)
        CurrentUserContext.setForTests("mgr-a", List.of("USER"));
        mvc.perform(post("/api/reviews/rev-1/fanpage-reply")
                        .header("Idempotency-Key", "k-down")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"fanpage-down\",\"content\":\"Test\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        assertThat(storedReplies).isEmpty();

        // Official Fanpage A manager sees FULL review + canFanpageReply=true
        mvc.perform(get("/api/places/place-x/posts").header("X-Fanpage-Id", "fanpage-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].accessMode").value("FULL"))
                .andExpect(jsonPath("$.data.content[0].author.id").value("author-u"))
                .andExpect(jsonPath("$.data.content[0].permissions.canFanpageReply").value(true));

        // Official Fanpage A posts official reply -> 201 Created + idempotent replay
        String payload = "{\"fanpageId\":\"fanpage-a\",\"content\":\"Cảm ơn bạn đã ghé chi nhánh X!\"}";
        String res = mvc.perform(post("/api/reviews/rev-1/fanpage-reply")
                        .header("Idempotency-Key", "k-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.fanpageId").value("fanpage-a"))
                .andExpect(jsonPath("$.data.official").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(res).doesNotContain("mgr-a").doesNotContain("author-u");

        mvc.perform(post("/api/reviews/rev-1/fanpage-reply")
                        .header("Idempotency-Key", "k-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated());
        assertThat(storedReplies).hasSize(1);

        // Outsider (Guest & Stranger) sees reply on ANONYMOUS_READ_ONLY without private metadata (AT-34)
        CurrentUserContext.clearForTests();
        String anonRaw = mvc.perform(get("/api/places/place-x/posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].accessMode").value("ANONYMOUS_READ_ONLY"))
                .andExpect(jsonPath("$.data.content[0].author").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].permissions.canViewAuthor").value(false))
                .andExpect(jsonPath("$.data.content[0].fanpageReplies[0].fanpageId").value("fanpage-a"))
                .andExpect(jsonPath("$.data.content[0].fanpageReplies[0].content").value("Cảm ơn bạn đã ghé chi nhánh X!"))
                .andReturn().getResponse().getContentAsString();
        assertThat(anonRaw)
                .doesNotContain("author-u")
                .doesNotContain("mgr-a")
                .doesNotContain(PRIVATE_MEDIA_URL);

        // Blocked user gets 404 on dedicated replies endpoint
        CurrentUserContext.setForTests("blocked-u", List.of("USER"));
        mvc.perform(get("/api/reviews/rev-1/fanpage-replies")).andExpect(status().isNotFound());

        // PERMANENTLY_CLOSED Place rejects new replies -> 409 PLACE_CLOSED
        reviewRow.put("business_status", "PERMANENTLY_CLOSED");
        CurrentUserContext.setForTests("mgr-a", List.of("USER"));
        mvc.perform(post("/api/reviews/rev-1/fanpage-reply")
                        .header("Idempotency-Key", "k-closed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fanpageId\":\"fanpage-a\",\"content\":\"Closed reply\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));

        // ARCHIVED or MERGED Place hides dedicated replies endpoint -> 404 PLACE_NOT_FOUND
        reviewRow.put("business_status", "ACTIVE");
        reviewRow.put("record_status", "ARCHIVED");
        CurrentUserContext.clearForTests();
        mvc.perform(get("/api/reviews/rev-1/fanpage-replies"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PLACE_NOT_FOUND"));
        reviewRow.put("record_status", "MERGED");
        mvc.perform(get("/api/reviews/rev-1/fanpage-replies"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PLACE_NOT_FOUND"));
    }

    @Test
    void fanpageIdentityCannotCreateReviewVoteOrMutateUserReview() throws Exception {
        CurrentUserContext.setForTests("mgr-a", List.of("USER"));

        // Creating REVIEW under Fanpage identity -> 403 FANPAGE_REVIEW_FORBIDDEN (AT-48)
        mvc.perform(post("/api/posts")
                        .header("Idempotency-Key", "k-fp-rev")
                        .header("X-Fanpage-Id", "fanpage-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"postType\":\"REVIEW\",\"visibility\":\"PUBLIC\",\"placeId\":\"place-x\",\"content\":\"Self\",\"review\":{\"authorScore\":5}}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FANPAGE_REVIEW_FORBIDDEN"));

        // CommunityRating under Fanpage identity -> 403 PERMISSION_DENIED (AT-48)
        mvc.perform(put("/api/reviews/rev-1/community-rating")
                        .header("Idempotency-Key", "k-fp-vote")
                        .header("X-Fanpage-Id", "fanpage-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"score\":5}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        // Editing or deleting user REVIEW -> 403 when using Fanpage header or readable, uniform 404 when unreadable FRIENDS review (#230)
        mvc.perform(patch("/api/reviews/rev-1")
                        .header("Idempotency-Key", "k-edit")
                        .header("X-Fanpage-Id", "fanpage-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"content\":\"Tamper\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        mvc.perform(put("/api/posts/rev-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Tamper PUT\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        mvc.perform(put("/api/posts/rev-1")
                        .header("X-Fanpage-Id", "fanpage-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Tamper PUT\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));

        reviewRow.put("privacy", "PUBLIC");
        mvc.perform(put("/api/posts/rev-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Tamper PUT public\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
        reviewRow.put("privacy", "FRIENDS");

        mvc.perform(delete("/api/posts/rev-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
    }
}
