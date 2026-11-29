package com.socialapp.reaction.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.reaction.client.CommentAccessClient;
import com.socialapp.reaction.client.PostAccessClient;
import com.socialapp.reaction.controller.ReactionController;
import com.socialapp.reaction.service.ReactionService;
import com.socialapp.reaction.service.ReactionTargetAccessService;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-40 (Issue #81) AC3: Reaction read/write privacy matrix on real PostgreSQL via
 * {@link ReactionController} + {@link HeaderAuthFilter} + {@link ReactionService}.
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
        "spring.jpa.properties.hibernate.default_schema=reaction_se214_40_test",
        "spring.jpa.properties.hibernate.hbm2ddl.create_namespaces=true"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ReactionService.class, ReactionTargetAccessService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_POSTGRES_TESTS", matches = "true")
class G3ReactionPrivacyAcceptancePostgresTest {

    private static final String FRIENDS_REVIEW = "se214-40-friends-review";
    private static final String AUTHOR = "g3-author";
    private static final String FRIEND = "g3-friend";
    private static final String FOLLOW_ONLY = "g3-follower";
    private static final String STRANGER = "g3-stranger";
    private static final String BLOCKED = "g3-blocked";

    private final ObjectMapper mapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Autowired private ReactionService reactionService;
    @Autowired private ReactionRepository reactionRepository;
    @MockBean private PostAccessClient postAccessClient;
    @MockBean private CommentAccessClient commentAccessClient;
    @MockBean private KafkaTemplate<String, Object> kafkaTemplate;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reactionRepository.deleteAll();
        reset(postAccessClient, commentAccessClient, kafkaTemplate);

        when(postAccessClient.check(FRIENDS_REVIEW, AUTHOR))
                .thenReturn(new ContentAccessResponse(true, true, AUTHOR));
        when(postAccessClient.check(FRIENDS_REVIEW, FRIEND))
                .thenReturn(new ContentAccessResponse(true, true, AUTHOR));
        when(postAccessClient.checkRead(FRIENDS_REVIEW, AUTHOR))
                .thenReturn(new ContentAccessResponse(true, true, null));
        when(postAccessClient.checkRead(FRIENDS_REVIEW, FRIEND))
                .thenReturn(new ContentAccessResponse(true, true, null));

        for (String denied : List.of("", STRANGER, FOLLOW_ONLY, BLOCKED)) {
            when(postAccessClient.check(FRIENDS_REVIEW, denied))
                    .thenReturn(new ContentAccessResponse(false, false, null));
            when(postAccessClient.checkRead(FRIENDS_REVIEW, denied))
                    .thenReturn(new ContentAccessResponse(true, false, null));
        }

        mvc = MockMvcBuilders.standaloneSetup(new ReactionController(reactionService))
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
    void ac3_reactionMatrixEnforcesGuestStrangerFollowOnlyBlockFriendAuthorAndClosedPlace() throws Exception {
        String body = "{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\",\"type\":\"LIKE\"}";

        // Guest -> 401 UNAUTHENTICATED on write, 404 on summary read.
        mvc.perform(put("/api/reactions").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/reactions/summary").param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                .andExpect(status().isNotFound());

        // Stranger, Follow-only, Blocked -> 404 (no existence leak, nothing written to PostgreSQL).
        for (String denied : List.of(STRANGER, FOLLOW_ONLY, BLOCKED)) {
            mvc.perform(put("/api/reactions")
                            .header("X-User-Id", denied).header("X-User-Roles", "USER")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/api/reactions/summary")
                            .header("X-User-Id", denied).header("X-User-Roles", "USER")
                            .param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                    .andExpect(status().isNotFound());
        }
        assertThat(reactionRepository.count()).isZero();

        // Friend & Author -> 200 OK.
        mvc.perform(put("/api/reactions")
                        .header("X-User-Id", FRIEND).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(FRIEND))
                .andExpect(jsonPath("$.data.type").value("LIKE"));
        mvc.perform(put("/api/reactions")
                        .header("X-User-Id", AUTHOR).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(AUTHOR));
        assertThat(reactionRepository.count()).isEqualTo(2);

        // Place PERMANENTLY_CLOSED -> 409 PLACE_CLOSED on new write while summary history remains 200 OK.
        when(postAccessClient.check(FRIENDS_REVIEW, FRIEND))
                .thenReturn(new ContentAccessResponse(true, false, AUTHOR, ContentAccessResponse.DENIAL_PLACE_CLOSED));
        mvc.perform(put("/api/reactions")
                        .header("X-User-Id", FRIEND).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\",\"type\":\"LOVE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
        mvc.perform(get("/api/reactions/summary")
                        .header("X-User-Id", FRIEND).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2));
        assertThat(reactionRepository.count()).isEqualTo(2);
    }
}
