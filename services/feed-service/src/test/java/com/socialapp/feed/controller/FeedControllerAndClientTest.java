package com.socialapp.feed.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.feed.client.FanpageClient;
import com.socialapp.feed.client.PostClient;
import com.socialapp.feed.client.UserClient;
import com.socialapp.feed.dto.PostDto;
import com.socialapp.feed.service.FeedPageOrder;
import com.socialapp.feed.service.FeedQueryService;
import com.socialapp.feed.service.FeedRecommendationCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FeedControllerAndClientTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private StringRedisTemplate redisTemplate;
    private ZSetOperations<String, String> zSetOps;
    private SetOperations<String, String> setOps;
    private PostClient postClient;
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        zSetOps = mock(ZSetOperations.class);
        setOps = mock(SetOperations.class);
        postClient = mock(PostClient.class);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members(anyString())).thenReturn(Set.of());

        // No recommendations here: this test covers the ordinary feed contract.
        FeedQueryService service = new FeedQueryService(redisTemplate, postClient, mock(FeedRecommendationCache.class),
                mock(FeedPageOrder.class), 0.30, 1.5, mock(UserClient.class));
        mvc = MockMvcBuilders.standaloneSetup(new FeedController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void feedMePassesThroughAllTypedPostProjectionFieldsFromPostServiceBatch_234() throws Exception {
        CurrentUserContext.setForTests("viewer-1", List.of("USER"));
        String batchItemJson = """
                {
                  "id": "rev-1",
                  "postId": "rev-1",
                  "authorId": "author-1",
                  "pageId": null,
                  "content": "Delicious pho",
                  "mediaUrls": ["/api/media/m1/content/media.jpg"],
                  "privacy": "PUBLIC",
                  "visibility": "PUBLIC",
                  "taggedUserIds": [],
                  "commentCount": 4,
                  "reactionCount": 12,
                  "pinned": false,
                  "shareCount": 1,
                  "createdAt": "%s",
                  "postType": "REVIEW",
                  "placeId": "place-42",
                  "publishStatus": "PUBLISHED",
                  "publishedAt": "%s",
                  "version": 3,
                  "editCount": 1,
                  "accessMode": "FULL",
                  "author": { "id": "author-1", "displayName": "Linh Chi" },
                  "permissions": {
                    "canViewAuthor": true,
                    "canReact": true,
                    "canComment": true,
                    "canRate": true,
                    "canFanpageReply": false
                  },
                  "review": {
                    "authorScore": 5,
                    "attributes": [{ "attributeId": "taste", "score": 5 }]
                  },
                  "fanpageReplies": [{
                    "id": "rep-1",
                    "reviewId": "rev-1",
                    "placeId": "place-42",
                    "fanpageId": "fp-7",
                    "fanpageName": "Pho Official",
                    "official": true,
                    "content": "Cam on ban!",
                    "createdAt": "%s",
                    "updatedAt": "%s"
                  }]
                }
                """.formatted(Instant.now().minusSeconds(30), Instant.now().minusSeconds(30),
                Instant.now().minusSeconds(10), Instant.now().minusSeconds(10));

        PostDto deserialized = mapper.readValue(batchItemJson, PostDto.class);
        when(zSetOps.reverseRange(eq("feed:viewer-1"), eq(0L), anyLong()))
                .thenReturn(new LinkedHashSet<>(List.of("rev-1")));
        when(postClient.getBatch("rev-1", "viewer-1")).thenReturn(ApiResponse.success(List.of(deserialized)));

        mvc.perform(get("/api/feed/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("rev-1"))
                .andExpect(jsonPath("$.data[0].postType").value("REVIEW"))
                .andExpect(jsonPath("$.data[0].placeId").value("place-42"))
                .andExpect(jsonPath("$.data[0].publishStatus").value("PUBLISHED"))
                .andExpect(jsonPath("$.data[0].version").value(3))
                .andExpect(jsonPath("$.data[0].editCount").value(1))
                .andExpect(jsonPath("$.data[0].author.id").value("author-1"))
                .andExpect(jsonPath("$.data[0].author.displayName").value("Linh Chi"))
                .andExpect(jsonPath("$.data[0].permissions.canRate").value(true))
                .andExpect(jsonPath("$.data[0].review.authorScore").value(5))
                .andExpect(jsonPath("$.data[0].review.attributes[0].attributeId").value("taste"))
                .andExpect(jsonPath("$.data[0].fanpageReplies[0].fanpageName").value("Pho Official"));
    }

    @Test
    void feedControllerRejectsInvalidPaginationAndHandlesEmptySeenSafely_230() throws Exception {
        CurrentUserContext.setForTests("viewer-1", List.of("USER"));
        mvc.perform(get("/api/feed/me").param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/feed/me").param("size", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/feed/me").param("size", "101")).andExpect(status().isBadRequest());

        mvc.perform(post("/api/feed/seen")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"postIds\":[null,\"  \"]}"))
                .andExpect(status().isOk());
    }

    @Test
    void feedFeignClientsUseInternalPaths_225() throws Exception {
        GetMapping userFriends = UserClient.class.getMethod("getFriendIds", String.class).getAnnotation(GetMapping.class);
        assertThat(userFriends).isNotNull();
        assertThat(userFriends.value()).containsExactly("/internal/users/{id}/friend-ids");

        GetMapping pageFollowers = FanpageClient.class.getMethod("getFollowers", String.class, int.class)
                .getAnnotation(GetMapping.class);
        assertThat(pageFollowers).isNotNull();
        assertThat(pageFollowers.value()).containsExactly("/internal/pages/{id}/followers");
    }
}
