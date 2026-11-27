package com.socialapp.comment.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.socialapp.comment.client.PostAccessClient;
import com.socialapp.comment.client.UserRelationshipClient;
import com.socialapp.comment.controller.CommentController;
import com.socialapp.comment.service.CommentBlockGuard;
import com.socialapp.comment.service.CommentService;
import com.socialapp.comment.service.CommentTargetAccessService;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.common.security.HeaderAuthFilter;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-40 (Issue #81) AC3: Comment read/write privacy matrix on real PostgreSQL via
 * {@link CommentController} + {@link HeaderAuthFilter} + {@link CommentService}.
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
        "spring.jpa.properties.hibernate.default_schema=comment_se214_40_test",
        "spring.jpa.properties.hibernate.hbm2ddl.create_namespaces=true"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CommentService.class, CommentTargetAccessService.class, CommentBlockGuard.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_POSTGRES_TESTS", matches = "true")
class G3CommentPrivacyAcceptancePostgresTest {

    private static final String FRIENDS_REVIEW = "se214-40-friends-review";
    private static final String AUTHOR = "g3-author";
    private static final String FRIEND = "g3-friend";
    private static final String FOLLOW_ONLY = "g3-follower";
    private static final String STRANGER = "g3-stranger";
    private static final String BLOCKED = "g3-blocked";

    private final ObjectMapper mapper = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Autowired private CommentService commentService;
    @Autowired private CommentRepository commentRepository;
    @MockBean private PostAccessClient postAccessClient;
    @MockBean private UserRelationshipClient relationshipClient;
    @MockBean private KafkaTemplate<String, Object> kafkaTemplate;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        commentRepository.deleteAll();
        reset(postAccessClient, relationshipClient, kafkaTemplate);
        when(relationshipClient.get(anyString(), anyString()))
                .thenReturn(new UserRelationshipClient.Relationship(false, false));
        when(relationshipClient.get(AUTHOR, FRIEND))
                .thenReturn(new UserRelationshipClient.Relationship(false, true));
        when(relationshipClient.get(AUTHOR, BLOCKED))
                .thenReturn(new UserRelationshipClient.Relationship(true, false));

        // Matches SE214 post-service /internal/posts/{id}/comment-access & comment-read-access:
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

        mvc = MockMvcBuilders.standaloneSetup(new CommentController(commentService))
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
    void ac3_commentMatrixEnforcesGuestStrangerFollowOnlyBlockFriendAuthorAndClosedPlace() throws Exception {
        // Friend & Author create comments; public payload omits targetOwnerId (never leaks REVIEW author).
        mvc.perform(post("/api/comments")
                        .header("X-User-Id", FRIEND).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\",\"content\":\"Quán này ổn áp\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.authorId").value(FRIEND))
                .andExpect(jsonPath("$.data.targetOwnerId").doesNotExist());
        mvc.perform(post("/api/comments")
                        .header("X-User-Id", AUTHOR).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\",\"content\":\"Cảm ơn bạn!\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.authorId").value(AUTHOR));
        assertThat(commentRepository.count()).isEqualTo(2);

        // Guest -> 401 on POST, 404 on GET (no existence leak).
        mvc.perform(post("/api/comments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\",\"content\":\"Guest\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/comments").param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                .andExpect(status().isNotFound());

        // Stranger, Follow-only, Blocked -> 404 on both POST and GET (fail-closed, no existence leak).
        for (String denied : List.of(STRANGER, FOLLOW_ONLY, BLOCKED)) {
            mvc.perform(post("/api/comments")
                            .header("X-User-Id", denied).header("X-User-Roles", "USER")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\",\"content\":\"Vượt quyền\"}"))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/api/comments")
                            .header("X-User-Id", denied).header("X-User-Roles", "USER")
                            .param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                    .andExpect(status().isNotFound());
        }
        assertThat(commentRepository.count()).isEqualTo(2);

        // Place PERMANENTLY_CLOSED: history stays 200 OK for Friend, new comments fail with 409 PLACE_CLOSED.
        when(postAccessClient.check(FRIENDS_REVIEW, FRIEND))
                .thenReturn(new ContentAccessResponse(true, false, AUTHOR, ContentAccessResponse.DENIAL_PLACE_CLOSED));
        mvc.perform(post("/api/comments")
                        .header("X-User-Id", FRIEND).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"POST\",\"targetId\":\"" + FRIENDS_REVIEW + "\",\"content\":\"Sau khi đóng\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
        mvc.perform(get("/api/comments")
                        .header("X-User-Id", FRIEND).header("X-User-Roles", "USER")
                        .param("targetType", "POST").param("targetId", FRIENDS_REVIEW))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(2));
        assertThat(commentRepository.count()).isEqualTo(2);
    }
}
