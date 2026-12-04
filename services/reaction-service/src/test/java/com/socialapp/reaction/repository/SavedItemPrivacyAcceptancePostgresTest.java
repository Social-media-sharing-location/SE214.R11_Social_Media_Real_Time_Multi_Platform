package com.socialapp.reaction.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.reaction.client.CommentAccessClient;
import com.socialapp.reaction.client.PostAccessClient;
import com.socialapp.reaction.controller.SavedItemController;
import com.socialapp.reaction.entity.SavedItem;
import com.socialapp.reaction.service.ReactionTargetAccessService;
import com.socialapp.reaction.service.SavedItemService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-76 (Issue #104) AC1-AC3: Saved items persistence, privacy, revocation, and
 * closed-place behavior on real PostgreSQL via
 * {@link SavedItemController} + {@link HeaderAuthFilter} + {@link SavedItemService}.
 */
@DataJpaTest(properties = {
        "spring.config.import=",
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false",
        "spring.kafka.listener.auto-startup=false",
        "spring.datasource.url=${POST_TEST_POSTGRES_URL}",
        "spring.datasource.username=${POST_TEST_POSTGRES_USER:postgres}",
        "spring.datasource.password=${POST_TEST_POSTGRES_PASSWORD:}",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.default_schema=saved_se214_76_test",
        "spring.jpa.properties.hibernate.hbm2ddl.create_namespaces=true"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({SavedItemService.class, ReactionTargetAccessService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_POSTGRES_TESTS", matches = "true")
class SavedItemPrivacyAcceptancePostgresTest {

    private static final String VIEWER = "saved-viewer-1";
    private static final String AUTHOR = "saved-author";
    private static final String FRIEND = "saved-friend";
    private static final String FOLLOW_ONLY = "saved-follower";
    private static final String STRANGER = "saved-stranger";
    private static final String BLOCKED = "saved-blocked";
    private static final String FRIENDS_REVIEW = "se214-76-friends-review";
    private static final Instant BASE_CREATED_AT = Instant.parse("2026-12-01T10:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Autowired private SavedItemService savedItemService;
    @Autowired private SavedItemRepository savedItemRepository;
    @MockBean private PostAccessClient postAccessClient;
    @MockBean private CommentAccessClient commentAccessClient;
    @MockBean private KafkaTemplate<String, Object> kafkaTemplate;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        savedItemRepository.deleteAll();
        reset(postAccessClient, commentAccessClient, kafkaTemplate);

        mvc = MockMvcBuilders.standaloneSetup(new SavedItemController(savedItemService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(
                        new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new HeaderAuthFilter())
                .build();
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void ac1_saveIdempotencyRecencyOrderTransactionalDeleteAndValidation() throws Exception {
        // Unauthenticated requests -> 401 with zero PostgreSQL writes.
        mvc.perform(put("/api/saved")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"post-1\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/saved").param("targetType", "POST").param("targetId", "post-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/saved/me").param("targetType", "POST").param("targetId", "post-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/saved/mine"))
                .andExpect(status().isUnauthorized());
        assertThat(savedItemRepository.count()).isZero();

        // Validation guards -> 400.
        mvc.perform(put("/api/saved")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"   \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/saved/mine")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("page", "-1").param("size", "20"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Invalid page parameters: page must be >= 0 and size must be between 1 and 100"));

        when(postAccessClient.check("post-1", VIEWER))
                .thenReturn(new ContentAccessResponse(true, true, AUTHOR));
        when(postAccessClient.check("post-2", VIEWER))
                .thenReturn(new ContentAccessResponse(true, true, AUTHOR));

        // Repeated PUT /api/saved reuses single row under uk_saved_item_target_user.
        MvcResult firstSave = performSave(VIEWER, "post-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.targetId").value("post-1"))
                .andReturn();
        String firstSavedId = extractSavedId(firstSave);

        performSave(VIEWER, "post-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(firstSavedId));
        assertThat(savedItemRepository.count()).isEqualTo(1);

        // Save second item and assign explicit timestamps to verify newest-saved-first order deterministically.
        performSave(VIEWER, "post-2")
                .andExpect(status().isOk());
        setSavedCreatedAt(VIEWER, TargetType.POST, "post-1", BASE_CREATED_AT);
        setSavedCreatedAt(VIEWER, TargetType.POST, "post-2", BASE_CREATED_AT.plusSeconds(10));

        mvc.perform(get("/api/saved/mine")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("page", "0").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content[0].targetId").value("post-2"))
                .andExpect(jsonPath("$.data.content[1].targetId").value("post-1"));

        mvc.perform(get("/api/saved/me")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "post-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.targetId").value("post-1"));

        // Transactional unsave deletes row and updates subsequent reads.
        mvc.perform(delete("/api/saved")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "post-1"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/saved/me")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "post-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").doesNotExist());

        mvc.perform(get("/api/saved/mine")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("page", "0").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].targetId").value("post-2"));
        assertThat(savedItemRepository.count()).isEqualTo(1);
    }

    @Test
    void ac2_revocationAfterDowngradeUnfriendBlockClosedPlaceAndLegacyRetiredRows() throws Exception {
        for (String postId : List.of("public-post", "friends-post", "legacy-blocked", "closed-saved")) {
            when(postAccessClient.check(postId, VIEWER))
                    .thenReturn(new ContentAccessResponse(true, true, "owner-" + postId));
        }

        performSave(VIEWER, "public-post").andExpect(status().isOk());
        performSave(VIEWER, "friends-post").andExpect(status().isOk());
        performSave(VIEWER, "legacy-blocked").andExpect(status().isOk());
        performSave(VIEWER, "closed-saved").andExpect(status().isOk());
        setSavedCreatedAt(VIEWER, TargetType.POST, "public-post", BASE_CREATED_AT);
        setSavedCreatedAt(VIEWER, TargetType.POST, "friends-post", BASE_CREATED_AT.plusSeconds(10));
        setSavedCreatedAt(VIEWER, TargetType.POST, "legacy-blocked", BASE_CREATED_AT.plusSeconds(20));
        setSavedCreatedAt(VIEWER, TargetType.POST, "closed-saved", BASE_CREATED_AT.plusSeconds(30));

        // Seed retired REEL and STORY rows directly in PostgreSQL.
        savedItemRepository.save(SavedItem.builder()
                .targetType(TargetType.REEL)
                .targetId("reel-1")
                .targetOwnerId("owner-reel")
                .userId(VIEWER)
                .build());
        savedItemRepository.save(SavedItem.builder()
                .targetType(TargetType.STORY)
                .targetId("story-1")
                .targetOwnerId("owner-story")
                .userId(VIEWER)
                .build());

        // Dynamic revocation: PUBLIC -> FRIENDS / unfriend, legacy block, and closed Place.
        when(postAccessClient.check("friends-post", VIEWER))
                .thenReturn(new ContentAccessResponse(false, false, null));
        when(postAccessClient.check("legacy-blocked", VIEWER))
                .thenReturn(new ContentAccessResponse(true, false, "author-blocked"));
        when(postAccessClient.check("closed-saved", VIEWER))
                .thenReturn(new ContentAccessResponse(true, false, "author-closed", ContentAccessResponse.DENIAL_PLACE_CLOSED));
        when(postAccessClient.check("closed-unsaved", VIEWER))
                .thenReturn(new ContentAccessResponse(true, false, "author-closed", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        MvcResult listResult = mvc.perform(get("/api/saved/mine")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("page", "0").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].targetId").value("closed-saved"))
                .andExpect(jsonPath("$.data.content[1].targetId").value("public-post"))
                .andReturn();
        String body = listResult.getResponse().getContentAsString();
        assertThat(body).doesNotContain("friends-post", "legacy-blocked", "reel-1", "story-1", "author-blocked", "owner-reel");

        // Multi-page scan skips revoked/retired rows cleanly across pages.
        mvc.perform(get("/api/saved/mine")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("page", "0").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.last").value(false))
                .andExpect(jsonPath("$.data.content[0].targetId").value("closed-saved"));
        mvc.perform(get("/api/saved/mine")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2))
                .andExpect(jsonPath("$.data.last").value(true))
                .andExpect(jsonPath("$.data.content[0].targetId").value("public-post"));

        // Direct /api/saved/me hides revoked/retired targets as 404 while preserving closed Place history.
        mvc.perform(get("/api/saved/me")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "friends-post"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/saved/me")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "legacy-blocked"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/saved/me")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "REEL").param("targetId", "reel-1"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/saved/me")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "STORY").param("targetId", "story-1"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/saved/me")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "closed-saved"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.targetId").value("closed-saved"));

        // New save on closed Place -> 409 PLACE_CLOSED without persisting; unsave succeeds for both closed and revoked items.
        performSave(VIEWER, "closed-unsaved")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
        assertThat(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "closed-unsaved", VIEWER))
                .isEmpty();

        mvc.perform(delete("/api/saved")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "closed-saved"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/saved")
                        .header("X-User-Id", VIEWER).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", "friends-post"))
                .andExpect(status().isOk());
        assertThat(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "closed-saved", VIEWER))
                .isEmpty();
        assertThat(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "friends-post", VIEWER))
                .isEmpty();
    }

    @Test
    void ac3_friendsReviewOutsiderZeroLeakMatrix() throws Exception {
        when(postAccessClient.check(FRIENDS_REVIEW, AUTHOR))
                .thenReturn(new ContentAccessResponse(true, true, AUTHOR));
        when(postAccessClient.check(FRIENDS_REVIEW, FRIEND))
                .thenReturn(new ContentAccessResponse(true, true, AUTHOR));
        for (String denied : List.of(STRANGER, FOLLOW_ONLY, BLOCKED)) {
            when(postAccessClient.check(FRIENDS_REVIEW, denied))
                    .thenReturn(new ContentAccessResponse(false, false, null));
        }

        // Guest -> 401.
        mvc.perform(put("/api/saved")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/saved/me")
                        .param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                .andExpect(status().isUnauthorized());

        // Stranger, Follow-only, Blocked -> 404 zero-leak and zero DB writes.
        for (String denied : List.of(STRANGER, FOLLOW_ONLY, BLOCKED)) {
            MvcResult putDenied = performSave(denied, FRIENDS_REVIEW)
                    .andExpect(status().isNotFound())
                    .andReturn();
            MvcResult getDenied = mvc.perform(get("/api/saved/me")
                            .header("X-User-Id", denied).header("X-User-Roles", "USER")
                            .param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                    .andExpect(status().isNotFound())
                    .andReturn();
            assertThat(putDenied.getResponse().getContentAsString()).doesNotContain(AUTHOR);
            assertThat(getDenied.getResponse().getContentAsString()).doesNotContain(AUTHOR);
        }
        assertThat(savedItemRepository.count()).isZero();

        // Friend and Author -> 200.
        for (String allowed : List.of(FRIEND, AUTHOR)) {
            performSave(allowed, FRIENDS_REVIEW)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.targetId").value(FRIENDS_REVIEW));
            mvc.perform(get("/api/saved/me")
                            .header("X-User-Id", allowed).header("X-User-Roles", "USER")
                            .param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.targetId").value(FRIENDS_REVIEW));
        }
        assertThat(savedItemRepository.count()).isEqualTo(2);
    }

    private ResultActions performSave(String userId, String targetId) throws Exception {
        return mvc.perform(put("/api/saved")
                .header("X-User-Id", userId)
                .header("X-User-Roles", "USER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetType\":\"POST\",\"targetId\":\"" + targetId + "\"}"));
    }

    private void setSavedCreatedAt(String userId, TargetType targetType, String targetId, Instant createdAt) {
        SavedItem item = savedItemRepository
                .findByTargetTypeAndTargetIdAndUserId(targetType, targetId, userId)
                .orElseThrow();
        item.setCreatedAt(createdAt);
        savedItemRepository.saveAndFlush(item);
    }

    private String extractSavedId(MvcResult result) throws Exception {
        JsonNode root = mapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("id").asText();
    }
}
