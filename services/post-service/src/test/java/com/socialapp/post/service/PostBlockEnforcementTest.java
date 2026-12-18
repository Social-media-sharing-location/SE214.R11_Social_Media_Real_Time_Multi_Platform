package com.socialapp.post.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.Privacy;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.dto.ShareRequest;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PostRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SE214-64: a block (either direction, as resolved by user-service) rejects new
 * interactions on a legacy post — comments and reactions (both go through
 * commentAccess) and shares — while the post itself and its history stay intact.
 */
@ExtendWith(MockitoExtension.class)
class PostBlockEnforcementTest {

    @Mock
    private PostRepository postRepository;
    @Mock
    private UserServiceClient userServiceClient;
    @Mock
    private FanpageAuthorizationClient fanpageAuthorizationClient;
    @Mock
    private PostRelationshipClient relationships;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private PostService postService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        postService = new PostService(postRepository, kafkaTemplate, userServiceClient, fanpageAuthorizationClient);
        ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
    }

    @AfterEach
    void clearUser() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void commentAccess_blockedViewer_isHiddenWithoutExistenceOrOwnerLeak() {
        when(postRepository.findById("post-1")).thenReturn(Optional.of(publicPost("post-1", "author")));
        when(relationships.get("author", "blocked-user")).thenReturn(new PostRelationshipClient.Relationship(true, false));

        ContentAccessResponse access = postService.commentAccess("post-1", "blocked-user");

        assertThat(access.exists()).isFalse();
        assertThat(access.accessible()).isFalse();
        assertThat(access.ownerId()).isNull();
    }

    @Test
    void commentAccess_unblockedViewer_isAllowed() {
        when(postRepository.findById("post-1")).thenReturn(Optional.of(publicPost("post-1", "author")));
        when(relationships.get("author", "viewer")).thenReturn(new PostRelationshipClient.Relationship(false, false));

        assertThat(postService.commentAccess("post-1", "viewer").accessible()).isTrue();
    }

    @Test
    void commentAccess_missingRelationshipAnswer_failsClosed() {
        when(postRepository.findById("post-1")).thenReturn(Optional.of(publicPost("post-1", "author")));
        when(relationships.get("author", "viewer")).thenReturn(null);

        assertThat(postService.commentAccess("post-1", "viewer").accessible()).isFalse();
    }

    @Test
    void commentAccess_author_needsNoRelationshipLookup() {
        when(postRepository.findById("post-1")).thenReturn(Optional.of(publicPost("post-1", "author")));

        assertThat(postService.commentAccess("post-1", "author").accessible()).isTrue();
        verifyNoInteractions(relationships);
    }

    @Test
    void sharePost_blockedViewer_returnsUniformNotFoundAndNothingIsSaved() {
        CurrentUserContext.setForTests("blocked-user", List.of("USER"));
        Post original = publicPost("post-1", "author");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(original));
        when(relationships.get("author", "blocked-user")).thenReturn(new PostRelationshipClient.Relationship(true, false));

        assertThatThrownBy(() -> postService.sharePost("post-1", new ShareRequest(null, Privacy.PUBLIC)))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(original.getShareCount()).isZero();
        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    private Post publicPost(String id, String authorId) {
        return Post.builder()
                .id(id)
                .authorId(authorId)
                .content("original content")
                .mediaUrls(List.of())
                .privacy(Privacy.PUBLIC)
                .customAudienceUserIds(List.of())
                .taggedUserIds(List.of())
                .build();
    }
}
