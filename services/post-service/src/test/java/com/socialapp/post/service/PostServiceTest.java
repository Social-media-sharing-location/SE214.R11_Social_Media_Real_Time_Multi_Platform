package com.socialapp.post.service;

import com.socialapp.common.enums.Privacy;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.event.PostTaggedEvent;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.dto.CreatePostRequest;
import com.socialapp.post.dto.ShareRequest;
import com.socialapp.post.dto.UpdatePostRequest;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PostRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for PostService. CurrentUserContext is set/cleared per test via
 * the test-support seam in common-lib (setForTests/clearForTests) rather than
 * going through a real HTTP request and HeaderAuthFilter.
 */
@ExtendWith(MockitoExtension.class)
class PostServiceTest {

    @Mock
    private PostRepository postRepository;
    @Mock
    private UserServiceClient userServiceClient;
    @Mock
    private FanpageAuthorizationClient fanpageAuthorizationClient;
    @Mock
    private com.socialapp.post.client.PostRelationshipClient typedRelationships;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private PostService postService;

    @BeforeEach
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        postService = new PostService(postRepository, kafkaTemplate, userServiceClient,
                fanpageAuthorizationClient);
        org.mockito.Mockito.lenient().when(typedRelationships.get(anyString(), anyString()))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "typedRelationships", typedRelationships);
    }

    private void friends(String author, String viewer) {
        when(typedRelationships.get(author, viewer))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
    }

    @AfterEach
    void clearUser() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void typedPublicBatchHidesAuthorFromBlockedViewer() {
        var post = existingPost("typed", "author");
        when(postRepository.findByIdIn(List.of("typed"))).thenReturn(List.of(post));
        var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
        when(relationships.get("author", "blocked"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(true, false));
        assertThat(postService.getVisiblePostsByIds(List.of("typed"), "blocked")).isEmpty();
        when(relationships.get("author", "friend"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
        assertThat(postService.getVisiblePostsByIds(List.of("typed"), "friend")).containsExactly(post);
    }

    @Test
    void closedTypedPlaceDeniesCommentAndReactionAccessEvenForAuthor() {
        var post = existingPost("typed", "author");
        when(postRepository.findById("typed")).thenReturn(Optional.of(post));
        when(postRepository.isInteractionClosed("typed")).thenReturn(true);
        var access = postService.commentAccess("typed", "author");
        assertThat(access.exists()).isTrue();
        assertThat(access.accessible()).isFalse();
        assertThat(access.denialCode()).isEqualTo(com.socialapp.common.dto.ContentAccessResponse.DENIAL_PLACE_CLOSED);
        assertThat(postService.getVisiblePost("typed", "author")).isSameAs(post);
    }

    @Test
    void closedTypedPlaceDeniesCommentAndReactionAccessForOtherViewersWhileHistoryStaysReadable() {
        var post = existingPost("typed", "author");
        when(postRepository.findById("typed")).thenReturn(Optional.of(post));
        when(postRepository.isInteractionClosed("typed")).thenReturn(true);
        var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
        when(relationships.get("author", "viewer"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));

        var access = postService.commentAccess("typed", "viewer");
        assertThat(access.exists()).isTrue();
        assertThat(access.accessible()).isFalse();
        assertThat(access.denialCode()).isEqualTo(com.socialapp.common.dto.ContentAccessResponse.DENIAL_PLACE_CLOSED);
        // Place-linked posts must check relationship only once (inside canView, not repeated in blockedWithAuthor).
        verify(relationships, times(1)).get("author", "viewer");
        assertThat(postService.getVisiblePost("typed", "viewer")).isSameAs(post);
    }

    @Test
    void commentAccess_repostOfClosedPlace_delegatesSingleQueryAndReturnsPlaceClosed() {
        Post repost = existingPost("repost-1", "sharer-1");
        repost.setSharedPostId("place-post-1");
        when(postRepository.findById("repost-1")).thenReturn(Optional.of(repost));
        when(postRepository.isInteractionClosed("repost-1")).thenReturn(true);
        noBlockBetween("sharer-1", "viewer-1");

        var access = postService.commentAccess("repost-1", "viewer-1");
        assertThat(access.exists()).isTrue();
        assertThat(access.accessible()).isFalse();
        assertThat(access.denialCode()).isEqualTo(com.socialapp.common.dto.ContentAccessResponse.DENIAL_PLACE_CLOSED);
        verify(postRepository, never()).findById("place-post-1");
    }

    @Test
    void sharePost_closedPlace_throwsPlaceClosedWithoutSavingOrIncrementingShareCount() {
        CurrentUserContext.setForTests("sharer-1", List.of("USER"));
        noBlockBetween("author-1", "sharer-1");
        Post original = existingPost("post-1", "author-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(original));
        when(postRepository.isInteractionClosed("post-1")).thenReturn(true);

        assertThatThrownBy(() -> postService.sharePost("post-1", new ShareRequest("repost", Privacy.PUBLIC)))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                    assertThat(failure.status()).isEqualTo(409);
                    assertThat(failure.code()).isEqualTo("PLACE_CLOSED");
                });

        assertThat(original.getShareCount()).isZero();
        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void sharePost_intermediateRepostOfClosedPlace_delegatesSingleQueryWithoutLoadingParentEntities() {
        CurrentUserContext.setForTests("sharer-2", List.of("USER"));
        noBlockBetween("sharer-1", "sharer-2");
        Post intermediateShare = existingPost("repost-1", "sharer-1");
        intermediateShare.setSharedPostId("place-post-1");
        when(postRepository.findById("repost-1")).thenReturn(Optional.of(intermediateShare));
        when(postRepository.isInteractionClosed("repost-1")).thenReturn(true);

        assertThatThrownBy(() -> postService.sharePost("repost-1", new ShareRequest("repost chain", Privacy.PUBLIC)))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                    assertThat(failure.status()).isEqualTo(409);
                    assertThat(failure.code()).isEqualTo("PLACE_CLOSED");
                });

        assertThat(intermediateShare.getShareCount()).isZero();
        verify(postRepository, never()).findById("place-post-1");
        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void closedTypedPlace_friendsPost_respectsPrivacyAndBlockForReadsWhileDenyingInteractions() {
        Post friendsPost = existingPost("typed-friends", "author");
        friendsPost.setPrivacy(Privacy.FRIENDS);
        when(postRepository.findById("typed-friends")).thenReturn(Optional.of(friendsPost));
        when(postRepository.isInteractionClosed("typed-friends")).thenReturn(true);
        var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
        when(relationships.get("author", "friend"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
        when(relationships.get("author", "stranger"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));
        when(relationships.get("author", "blocked-friend"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(true, true));

        // Author and unblocked friend keep read access to history, while interactions are closed with PLACE_CLOSED
        assertThat(postService.getVisiblePost("typed-friends", "author")).isSameAs(friendsPost);
        assertThat(postService.getVisiblePost("typed-friends", "friend")).isSameAs(friendsPost);
        assertThat(postService.commentAccess("typed-friends", "author").denialCode())
                .isEqualTo(com.socialapp.common.dto.ContentAccessResponse.DENIAL_PLACE_CLOSED);
        assertThat(postService.commentAccess("typed-friends", "friend").denialCode())
                .isEqualTo(com.socialapp.common.dto.ContentAccessResponse.DENIAL_PLACE_CLOSED);

        // Unauthorized or blocked viewers get exists=false without authorId or PLACE_CLOSED leak
        var strangerAccess = postService.commentAccess("typed-friends", "stranger");
        assertThat(strangerAccess.exists()).isFalse();
        assertThat(strangerAccess.ownerId()).isNull();
        assertThat(strangerAccess.denialCode()).isNull();

        // Guest, stranger, and blocked viewer cannot read FRIENDS history
        assertThatThrownBy(() -> postService.getVisiblePost("typed-friends", null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> postService.getVisiblePost("typed-friends", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> postService.getVisiblePost("typed-friends", "blocked-friend"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private Post existingPost(String id, String authorId) {
        return Post.builder()
                .id(id)
                .authorId(authorId)
                .content("original content")
                .mediaUrls(List.of())
                .privacy(Privacy.PUBLIC)
                .customAudienceUserIds(List.of())
                .taggedUserIds(List.of())
                .commentCount(0)
                .reactionCount(0)
                .build();
    }

    private CreatePostRequest createRequest(String content, Privacy privacy) {
        return new CreatePostRequest(content, null, privacy, null, null, null, null);
    }

    @Test
    void createPost_withContent_savesAndPublishesEvent() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreatePostRequest request = createRequest("Hello world", Privacy.PUBLIC);
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post saved = postService.createPost(request);

        assertThat(saved.getAuthorId()).isEqualTo("author-1");
        assertThat(saved.getContent()).isEqualTo("Hello world");

        ArgumentCaptor<PostCreatedEvent> captor = ArgumentCaptor.forClass(PostCreatedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.POST_CREATED), eq(saved.getId()), captor.capture());
        assertThat(captor.getValue().authorId()).isEqualTo("author-1");
        assertThat(captor.getValue().privacy()).isEqualTo("PUBLIC");
    }

    @Test
    void createPost_mediaOnlyNoContent_isAllowed() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreatePostRequest request = new CreatePostRequest(null, List.of("http://img/1.png"), null, null, null, null, null);
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post saved = postService.createPost(request);

        assertThat(saved.getMediaUrls()).containsExactly("http://img/1.png");
        // privacy wasn't specified — service must default it to PUBLIC.
        assertThat(saved.getPrivacy()).isEqualTo(Privacy.PUBLIC);
    }

    @Test
    void createPost_noContentAndNoMedia_throwsBadRequest() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreatePostRequest request = new CreatePostRequest("   ", List.of(), Privacy.PUBLIC, null, null, null, null);

        assertThatThrownBy(() -> postService.createPost(request))
                .isInstanceOf(BadRequestException.class);

        verify(postRepository, never()).save(any());
    }

    @Test
    void createPost_profaneContent_throwsBadRequestAndNeverSaves() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreatePostRequest request = createRequest("what the fuck is this", Privacy.PUBLIC);

        assertThatThrownBy(() -> postService.createPost(request))
                .isInstanceOf(BadRequestException.class);

        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void createPost_customPrivacyWithEmptyAudience_throwsBadRequestAndNeverSaves() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreatePostRequest request = new CreatePostRequest("hi", null, Privacy.CUSTOM, null, null, List.of(), null);

        assertThatThrownBy(() -> postService.createPost(request))
                .isInstanceOf(BadRequestException.class);

        verify(postRepository, never()).save(any());
    }

    @Test
    void createPost_customPrivacyWithAudience_savesSuccessfully() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreatePostRequest request = new CreatePostRequest("hi", null, Privacy.CUSTOM, null, null, List.of("friend-1", "friend-2"), null);
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post saved = postService.createPost(request);

        assertThat(saved.getPrivacy()).isEqualTo(Privacy.CUSTOM);
        assertThat(saved.getCustomAudienceUserIds()).containsExactly("friend-1", "friend-2");
    }

    @Test
    void createPost_withTaggedUsers_publishesOneEventPerTaggedUser() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreatePostRequest request = new CreatePostRequest("hi", null, Privacy.PUBLIC, null, null, null, List.of("tagged-1", "tagged-2"));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post saved = postService.createPost(request);

        assertThat(saved.getTaggedUserIds()).containsExactly("tagged-1", "tagged-2");
        ArgumentCaptor<PostTaggedEvent> captor = ArgumentCaptor.forClass(PostTaggedEvent.class);
        verify(kafkaTemplate, times(2)).send(eq(KafkaTopics.POST_TAGGED), any(), captor.capture());
        assertThat(captor.getAllValues()).extracting(PostTaggedEvent::taggedUserId).containsExactlyInAnyOrder("tagged-1", "tagged-2");
    }

    @Test
    void createPost_groupTarget_isRejectedBecauseGroupsAreNotInP0() {
        CurrentUserContext.setForTests("member-1", List.of("USER"));

        assertThatThrownBy(() -> postService.createPost(new CreatePostRequest("group post", null, Privacy.PUBLIC,
                "group-1", null, null, null))).isInstanceOf(BadRequestException.class);

        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void getVisiblePost_legacyGroupPost_onlyAuthorCanStillRead() {
        Post legacy = existingPost("legacy-group", "author-1");
        legacy.setGroupId("group-1");
        when(postRepository.findById("legacy-group")).thenReturn(Optional.of(legacy));

        assertThat(postService.getVisiblePost("legacy-group", "author-1")).isSameAs(legacy);
        assertThatThrownBy(() -> postService.getVisiblePost("legacy-group", "member-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> postService.getVisiblePost("legacy-group", null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(postService.commentAccess("legacy-group", "member-1").accessible()).isFalse();
    }

    @Test
    void getVisiblePost_legacyReelShare_remainsReadableUnderNormalPrivacy() {
        Post legacy = existingPost("legacy-reel-share", "author-1");
        legacy.setSharedReelId("reel-1");
        when(postRepository.findById("legacy-reel-share")).thenReturn(Optional.of(legacy));

        assertThat(postService.getVisiblePost("legacy-reel-share", "viewer-1")).isSameAs(legacy);
    }

    @Test
    void createPost_pageEditor_isAuthorized() {
        CurrentUserContext.setForTests("editor-1", List.of("USER"));
        when(fanpageAuthorizationClient.canManagePosts("page-1", "editor-1")).thenReturn(true);
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post saved = postService.createPost(new CreatePostRequest("page post", null, Privacy.PUBLIC,
                null, "page-1", null, null));

        assertThat(saved.getPageId()).isEqualTo("page-1");
        verify(kafkaTemplate).send(eq(KafkaTopics.POST_CREATED), eq(saved.getId()), any(PostCreatedEvent.class));
    }

    @Test
    void createPost_removedPageManager_isRejectedBeforePostOrEvent() {
        CurrentUserContext.setForTests("removed-manager", List.of("USER"));
        when(fanpageAuthorizationClient.canManagePosts("page-1", "removed-manager")).thenReturn(false);

        assertThatThrownBy(() -> postService.createPost(new CreatePostRequest("page post", null, Privacy.PUBLIC,
                null, "page-1", null, null))).isInstanceOf(ForbiddenException.class);

        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void createPost_targetingGroupAndPage_isRejectedBeforeAuthorizationOrSideEffects() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));

        assertThatThrownBy(() -> postService.createPost(new CreatePostRequest("invalid", null, Privacy.PUBLIC,
                "group-1", "page-1", null, null))).isInstanceOf(BadRequestException.class);

        verify(fanpageAuthorizationClient, never()).canManagePosts(any(), any());
        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void updatePost_editingInProfanity_throwsBadRequestAndNeverSaves() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));

        assertThatThrownBy(() -> postService.updatePost("post-1", new UpdatePostRequest("you bitch", null, null, null, null)))
                .isInstanceOf(BadRequestException.class);

        verify(postRepository, never()).save(any());
    }

    @Test
    void updatePost_settingCustomPrivacyWithoutAudience_throwsBadRequest() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));

        assertThatThrownBy(() -> postService.updatePost("post-1", new UpdatePostRequest(null, null, Privacy.CUSTOM, null, null)))
                .isInstanceOf(BadRequestException.class);

        verify(postRepository, never()).save(any());
    }

    @Test
    void updatePost_addingNewTags_onlyNotifiesNewlyAddedOnes() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        post.setTaggedUserIds(List.of("already-tagged"));
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        postService.updatePost("post-1", new UpdatePostRequest(null, null, null, null, List.of("already-tagged", "new-tag")));

        ArgumentCaptor<PostTaggedEvent> captor = ArgumentCaptor.forClass(PostTaggedEvent.class);
        verify(kafkaTemplate, times(1)).send(eq(KafkaTopics.POST_TAGGED), any(), captor.capture());
        assertThat(captor.getValue().taggedUserId()).isEqualTo("new-tag");
    }

    @Test
    void removeForModeration_existingPost_deletesIt() {
        Post post = existingPost("post-1", "author-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));

        postService.removeForModeration("post-1");

        verify(postRepository).delete(post);
    }

    @Test
    void removeForModeration_missingPost_isNoOp() {
        when(postRepository.findById("missing")).thenReturn(Optional.empty());

        postService.removeForModeration("missing");

        verify(postRepository, never()).delete(any(Post.class));
    }

    @Test
    void getPost_found_returnsIt() {
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));

        Post found = postService.getPost("post-1");

        assertThat(found.getId()).isEqualTo("post-1");
    }

    @Test
    void getPost_missing_throwsResourceNotFound() {
        when(postRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> postService.getPost("missing"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getVisiblePost_privateContentIsHiddenFromOtherViewers() {
        Post privatePost = existingPost("private-1", "author-1");
        privatePost.setPrivacy(Privacy.PRIVATE);
        when(postRepository.findById("private-1")).thenReturn(Optional.of(privatePost));

        assertThatThrownBy(() -> postService.getVisiblePost("private-1", "viewer-1"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getVisiblePost_ownerAndPublicViewerCanRead() {
        Post post = existingPost("post-1", "author-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));

        assertThat(postService.getVisiblePost("post-1", "viewer-1")).isSameAs(post);
    }

    @Test
    void getVisiblePostsByIdsFiltersPrivateItemsFromBatch() {
        Post publicPost = existingPost("public-1", "author-1");
        Post privatePost = existingPost("private-1", "author-1");
        privatePost.setPrivacy(Privacy.PRIVATE);
        when(postRepository.findByIdIn(List.of("public-1", "private-1")))
                .thenReturn(List.of(publicPost, privatePost));

        List<Post> result = postService.getVisiblePostsByIds(List.of("public-1", "private-1"), "viewer-1");

        assertThat(result).containsExactly(publicPost);
    }

    @Test
    void updatePost_byAuthor_updatesFields() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post updated = postService.updatePost("post-1", new UpdatePostRequest("edited content", null, null, null, null));

        assertThat(updated.getContent()).isEqualTo("edited content");
        assertThat(updated.getUpdatedAt()).isNotNull();
    }

    @Test
    void updatePost_publicToFriendsDowngrade_revokesBatchAndSavedAccessForNonFriends() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));
        when(postRepository.findByIdIn(List.of("post-1"))).thenReturn(List.of(post));
        when(relationships.get("author-1", "friend-1"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
        when(relationships.get("author-1", "stranger"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));

        Post updated = postService.updatePost("post-1", new UpdatePostRequest(null, null, Privacy.FRIENDS, null, null));

        assertThat(updated.getPrivacy()).isEqualTo(Privacy.FRIENDS);
        assertThat(postService.getVisiblePostsByIds(List.of("post-1"), null)).isEmpty();
        assertThat(postService.getVisiblePostsByIds(List.of("post-1"), "stranger")).isEmpty();
        assertThat(postService.getVisiblePostsByIds(List.of("post-1"), "friend-1")).containsExactly(post);
        assertThat(postService.getVisiblePostsByIds(List.of("post-1"), "author-1")).containsExactly(post);

        var guestAccess = postService.commentAccess("post-1", null);
        assertThat(guestAccess.exists()).isFalse();
        assertThat(guestAccess.accessible()).isFalse();

        var strangerAccess = postService.commentAccess("post-1", "stranger");
        assertThat(strangerAccess.exists()).isFalse();
        assertThat(strangerAccess.accessible()).isFalse();
        assertThat(strangerAccess.ownerId()).isNull();

        var friendAccess = postService.commentAccess("post-1", "friend-1");
        assertThat(friendAccess.exists()).isTrue();
        assertThat(friendAccess.accessible()).isTrue();
        assertThat(friendAccess.ownerId()).isEqualTo("author-1");

        var authorAccess = postService.commentAccess("post-1", "author-1");
        assertThat(authorAccess.exists()).isTrue();
        assertThat(authorAccess.accessible()).isTrue();
    }

    @Test
    void updatePost_byNonAuthor_throwsForbidden() {
        CurrentUserContext.setForTests("someone-else", List.of("USER"));
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));

        assertThatThrownBy(() -> postService.updatePost("post-1", new UpdatePostRequest("hacked", null, null, null, null)))
                .isInstanceOf(ForbiddenException.class);

        verify(postRepository, never()).save(any());
    }

    @Test
    void updatePost_ownerMustUseTypedPatchWhenStoredPostHasType() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        String originalContent = post.getContent();
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));
        when(postRepository.isPlaceLinked("post-1")).thenReturn(true);

        assertThatThrownBy(() -> postService.updatePost("post-1", new UpdatePostRequest("edited", null, null, null, null)))
                .isInstanceOf(PostPayloadFailure.class);
        assertThat(post.getContent()).isEqualTo(originalContent);
        verify(postRepository, never()).save(any());
    }

    @Test
    void deletePost_byAuthor_deletes() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));

        postService.deletePost("post-1");

        verify(postRepository).delete(post);
    }

    @Test
    void deletePost_byNonAuthor_throwsForbiddenAndNeverDeletes() {
        CurrentUserContext.setForTests("someone-else", List.of("USER"));
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));

        assertThatThrownBy(() -> postService.deletePost("post-1"))
                .isInstanceOf(ForbiddenException.class);

        verify(postRepository, never()).delete(any(Post.class));
    }

    @Test
    void deletePost_byFanpageManagerOnUserReview_throwsForbidden_AT33() {
        CurrentUserContext.setForTests("fanpage-manager-1", List.of("USER"));
        Post userReview = existingPost("review-1", "user-1");
        when(postRepository.findById("review-1")).thenReturn(Optional.of(userReview));

        // AT-33: Fanpage Manager của Place gọi API sửa/xóa REVIEW của User -> 403 PERMISSION_DENIED
        assertThatThrownBy(() -> postService.deletePost("review-1"))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Only the author can delete this post");

        verify(postRepository, never()).delete(any(Post.class));
    }

    @Test
    void incrementCommentCount_existingPost_incrementsAndSaves() {
        Post post = existingPost("post-1", "author-1");
        post.setCommentCount(2);
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));

        postService.incrementCommentCount("post-1");

        assertThat(post.getCommentCount()).isEqualTo(3);
        verify(postRepository).save(post);
    }

    @Test
    void incrementCommentCount_missingPost_isNoOp() {
        when(postRepository.findById("missing")).thenReturn(Optional.empty());

        postService.incrementCommentCount("missing");

        verify(postRepository, never()).save(any());
    }

    @Test
    void friendsPostsInABatchAskForEachAuthorOnceAndNeverLoadAFriendList() {
        List<Post> posts = List.of(existingPost("p1", "author-1"), existingPost("p2", "author-1"));
        posts.forEach(post -> post.setPrivacy(Privacy.FRIENDS));
        when(postRepository.findByIdIn(List.of("p1", "p2"))).thenReturn(posts);
        friends("author-1", "friend-1");

        assertThat(postService.getVisiblePostsByIds(List.of("p1", "p2"), "friend-1")).isEqualTo(posts);

        verify(typedRelationships, times(1)).get("author-1", "friend-1");
        verify(userServiceClient, never()).getFriendIds(any());
    }

    @Test
    void recentVisibleByAuthor_followOnlyViewerNeverQueriesFriendsPosts() {
        Post publicPost = existingPost("public-1", "author-1");
        when(userServiceClient.getFriendIds("author-1")).thenReturn(List.of("friend-1"));
        when(postRepository.findByAuthorIdAndPrivacyIn(eq("author-1"), any(), any(Pageable.class)))
                .thenReturn(new SliceImpl<>(List.of(publicPost)));

        assertThat(postService.getRecentVisibleByAuthor("author-1", "follower-1", 20)).containsExactly(publicPost);

        verify(postRepository).findByAuthorIdAndPrivacyIn(eq("author-1"),
                eq(java.util.Set.of(Privacy.PUBLIC, Privacy.CUSTOM)), any(Pageable.class));
    }

    @Test
    void recentVisibleByAuthor_friendAlsoQueriesFriendsPosts() {
        Post friendsPost = existingPost("friends-1", "author-1");
        friendsPost.setPrivacy(Privacy.FRIENDS);
        Post publicPost = existingPost("public-1", "author-1");
        when(userServiceClient.getFriendIds("author-1")).thenReturn(List.of("friend-1"));
        friends("author-1", "friend-1");
        when(postRepository.findByAuthorIdAndPrivacyIn(eq("author-1"), any(), any(Pageable.class)))
                .thenReturn(new SliceImpl<>(List.of(friendsPost, publicPost)));

        assertThat(postService.getRecentVisibleByAuthor("author-1", "friend-1", 20))
                .containsExactly(friendsPost, publicPost);
        verify(postRepository).findByAuthorIdAndPrivacyIn(eq("author-1"),
                eq(java.util.Set.of(Privacy.PUBLIC, Privacy.FRIENDS, Privacy.CUSTOM)), any(Pageable.class));
    }

    @Test
    void recentVisibleByAuthor_readsNextPagesUntilLimitReadablePostsAreFound() {
        // The newest 20 candidates are CUSTOM posts the follower is not in, so none is readable.
        List<Post> unreadable = java.util.stream.IntStream.range(0, 20).mapToObj(i -> {
            Post post = existingPost("custom-" + i, "author-1");
            post.setPrivacy(Privacy.CUSTOM);
            post.setCustomAudienceUserIds(List.of("someone-else"));
            return post;
        }).toList();
        List<Post> readable = java.util.stream.IntStream.range(0, 25)
                .mapToObj(i -> existingPost("public-" + i, "author-1")).toList();
        when(userServiceClient.getFriendIds("author-1")).thenReturn(List.of());
        when(postRepository.findByAuthorIdAndPrivacyIn(eq("author-1"), any(), any(Pageable.class)))
                .thenAnswer(inv -> {
                    Pageable pageable = inv.getArgument(2);
                    List<Post> page = switch (pageable.getPageNumber()) {
                        case 0 -> unreadable;
                        case 1 -> readable.subList(0, 20);
                        default -> readable.subList(20, 25);
                    };
                    return new SliceImpl<>(page, pageable, pageable.getPageNumber() < 2);
                });

        List<Post> result = postService.getRecentVisibleByAuthor("author-1", "follower-1", 20);

        assertThat(result).hasSize(20).containsExactlyElementsOf(readable.subList(0, 20));
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(postRepository, times(2)).findByAuthorIdAndPrivacyIn(eq("author-1"), any(), captor.capture());
        assertThat(captor.getAllValues()).extracting(Pageable::getPageNumber).containsExactly(0, 1);
    }

    @Test
    void recentVisibleByAuthor_stopsAtLastPageWithFewerPosts() {
        Post publicPost = existingPost("public-1", "author-1");
        when(userServiceClient.getFriendIds("author-1")).thenReturn(List.of());
        when(postRepository.findByAuthorIdAndPrivacyIn(eq("author-1"), any(), any(Pageable.class)))
                .thenReturn(new SliceImpl<>(List.of(publicPost), PageRequest.of(0, 20), false));

        assertThat(postService.getRecentVisibleByAuthor("author-1", "follower-1", 20)).containsExactly(publicPost);
        verify(postRepository, times(1)).findByAuthorIdAndPrivacyIn(eq("author-1"), any(), any(Pageable.class));
    }

    @Test
    void recentVisibleByAuthor_requestsNewestFirstWithinABoundedPage() {
        when(userServiceClient.getFriendIds("author-1")).thenReturn(List.of());
        when(postRepository.findByAuthorIdAndPrivacyIn(eq("author-1"), any(), any(Pageable.class)))
                .thenReturn(new SliceImpl<>(List.of()));

        postService.getRecentVisibleByAuthor("author-1", "follower-1", 10_000);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(postRepository).findByAuthorIdAndPrivacyIn(eq("author-1"), any(), captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(50);
        assertThat(captor.getValue().getSort().getOrderFor("createdAt").isDescending()).isTrue();
    }

    @Test
    void applyReactionDelta_added_incrementsAtomicallyInSql() {
        postService.applyReactionDelta("post-1", false);

        verify(postRepository).addReactionDelta("post-1", 1);
        verify(postRepository, never()).save(any());
    }

    @Test
    void applyReactionDelta_removed_decrementsAtomicallyInSql() {
        postService.applyReactionDelta("post-1", true);

        verify(postRepository).addReactionDelta("post-1", -1);
        verify(postRepository, never()).save(any());
    }

    @Test
    void reactionCount_transientNegativeSumIsReadAsZero() {
        Post post = existingPost("post-1", "author-1");
        post.setReactionCount(-1);

        assertThat(post.getReactionCount()).isZero();
    }

    @Test
    void reactionCount_isNotWrittenByOrdinaryPostSaves() throws Exception {
        var column = Post.class.getDeclaredField("reactionCount").getAnnotation(jakarta.persistence.Column.class);

        assertThat(column).isNotNull();
        assertThat(column.updatable()).isFalse();
    }

    @Test
    void pinPost_byAuthor_setsPinnedTrue() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post pinned = postService.pinPost("post-1");

        assertThat(pinned.isPinned()).isTrue();
        assertThat(pinned.getUpdatedAt()).isNotNull();
    }

    @Test
    void pinPost_byNonAuthor_throwsForbiddenAndNeverSaves() {
        CurrentUserContext.setForTests("someone-else", List.of("USER"));
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));

        assertThatThrownBy(() -> postService.pinPost("post-1"))
                .isInstanceOf(ForbiddenException.class);

        verify(postRepository, never()).save(any());
    }

    @Test
    void unpinPost_byAuthor_setsPinnedFalse() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        post.setPinned(true);
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post unpinned = postService.unpinPost("post-1");

        assertThat(unpinned.isPinned()).isFalse();
    }

    @Test
    void unpinPost_byNonAuthor_throwsForbiddenAndNeverSaves() {
        CurrentUserContext.setForTests("someone-else", List.of("USER"));
        Post post = existingPost("post-1", "author-1");
        post.setPinned(true);
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));

        assertThatThrownBy(() -> postService.unpinPost("post-1"))
                .isInstanceOf(ForbiddenException.class);

        verify(postRepository, never()).save(any());
    }

    @Test
    void getPostsByAuthor_delegatesToRepositoryWithGivenPageable() {
        Pageable pageable = PageRequest.of(0, 20);
        Post post = existingPost("post-1", "author-1");
        Page<Post> page = new PageImpl<>(List.of(post));
        when(postRepository.findByAuthorId("author-1", pageable)).thenReturn(page);

        Page<Post> result = postService.getPostsByAuthor("author-1", pageable);

        assertThat(result.getContent()).containsExactly(post);
    }

    // ---------- privacy enforcement ----------

    @Test
    void getPostsByAuthor_privatePost_hiddenFromNonAuthor() {
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        Pageable pageable = PageRequest.of(0, 20);
        Post privatePost = existingPost("post-1", "author-1");
        privatePost.setPrivacy(Privacy.PRIVATE);
        when(postRepository.findByAuthorId("author-1", pageable)).thenReturn(new PageImpl<>(List.of(privatePost)));

        Page<Post> result = postService.getPostsByAuthor("author-1", pageable);

        assertThat(result.getContent()).isEmpty();
    }

    @Test
    void getPostsByAuthor_privatePost_visibleToAuthor() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Pageable pageable = PageRequest.of(0, 20);
        Post privatePost = existingPost("post-1", "author-1");
        privatePost.setPrivacy(Privacy.PRIVATE);
        when(postRepository.findByAuthorId("author-1", pageable)).thenReturn(new PageImpl<>(List.of(privatePost)));

        Page<Post> result = postService.getPostsByAuthor("author-1", pageable);

        assertThat(result.getContent()).containsExactly(privatePost);
    }

    @Test
    void getPostsByAuthor_friendsOnlyPost_visibleToFriend() {
        CurrentUserContext.setForTests("friend-1", List.of("USER"));
        Pageable pageable = PageRequest.of(0, 20);
        Post friendsPost = existingPost("post-1", "author-1");
        friendsPost.setPrivacy(Privacy.FRIENDS);
        when(postRepository.findByAuthorId("author-1", pageable)).thenReturn(new PageImpl<>(List.of(friendsPost)));
        friends("author-1", "friend-1");

        Page<Post> result = postService.getPostsByAuthor("author-1", pageable);

        assertThat(result.getContent()).containsExactly(friendsPost);
    }

    @Test
    void getPostsByAuthor_friendsOnlyPost_hiddenFromNonFriend() {
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        Pageable pageable = PageRequest.of(0, 20);
        Post friendsPost = existingPost("post-1", "author-1");
        friendsPost.setPrivacy(Privacy.FRIENDS);
        when(postRepository.findByAuthorId("author-1", pageable)).thenReturn(new PageImpl<>(List.of(friendsPost)));

        Page<Post> result = postService.getPostsByAuthor("author-1", pageable);

        assertThat(result.getContent()).isEmpty();
    }

    @Test
    void getPostsByAuthor_customAudiencePost_visibleOnlyToListedUsers() {
        Pageable pageable = PageRequest.of(0, 20);
        Post customPost = existingPost("post-1", "author-1");
        customPost.setPrivacy(Privacy.CUSTOM);
        customPost.setCustomAudienceUserIds(List.of("invited-1"));
        when(postRepository.findByAuthorId("author-1", pageable)).thenReturn(new PageImpl<>(List.of(customPost)));

        CurrentUserContext.setForTests("invited-1", List.of("USER"));
        assertThat(postService.getPostsByAuthor("author-1", pageable).getContent()).containsExactly(customPost);

        CurrentUserContext.setForTests("not-invited", List.of("USER"));
        assertThat(postService.getPostsByAuthor("author-1", pageable).getContent()).isEmpty();
    }

    @Test
    void getPostsByAuthor_publicPost_visibleToUnauthenticatedViewer() {
        Pageable pageable = PageRequest.of(0, 20);
        Post publicPost = existingPost("post-1", "author-1");
        when(postRepository.findByAuthorId("author-1", pageable)).thenReturn(new PageImpl<>(List.of(publicPost)));

        Page<Post> result = postService.getPostsByAuthor("author-1", pageable);

        assertThat(result.getContent()).containsExactly(publicPost);
    }

    // ---------- sharePost ----------

    /** Share is a new interaction, so it asks user-service whether a block exists. */
    private void noBlockBetween(String authorId, String viewerId) {
        var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
        when(relationships.get(authorId, viewerId))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));
    }

    @Test
    void sharePost_publicPost_savesShareAndIncrementsShareCountAndPublishesEvent() {
        CurrentUserContext.setForTests("sharer-1", List.of("USER"));
        noBlockBetween("author-1", "sharer-1");
        Post original = existingPost("post-1", "author-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(original));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post shared = postService.sharePost("post-1", new ShareRequest("check this out", Privacy.PUBLIC));

        assertThat(shared.getAuthorId()).isEqualTo("sharer-1");
        assertThat(shared.getSharedPostId()).isEqualTo("post-1");
        assertThat(shared.getContent()).isEqualTo("check this out");
        assertThat(original.getShareCount()).isEqualTo(1);

        ArgumentCaptor<PostCreatedEvent> captor = ArgumentCaptor.forClass(PostCreatedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.POST_CREATED), eq(shared.getId()), captor.capture());
        assertThat(captor.getValue().authorId()).isEqualTo("sharer-1");
    }

    @Test
    void sharePost_privatePostByOtherUser_returnsUniformNotFoundAndNeverSaves() {
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        Post original = existingPost("post-1", "author-1");
        original.setPrivacy(Privacy.PRIVATE);
        when(postRepository.findById("post-1")).thenReturn(Optional.of(original));

        assertThatThrownBy(() -> postService.sharePost("post-1", new ShareRequest(null, Privacy.PUBLIC)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(postRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void sharePost_missingOriginal_throwsResourceNotFound() {
        when(postRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> postService.sharePost("missing", new ShareRequest(null, Privacy.PUBLIC)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void sharePost_profaneComment_throwsBadRequestAndNeverSaves() {
        CurrentUserContext.setForTests("sharer-1", List.of("USER"));
        noBlockBetween("author-1", "sharer-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));

        assertThatThrownBy(() -> postService.sharePost("post-1", new ShareRequest("you bitch", Privacy.PUBLIC)))
                .isInstanceOf(BadRequestException.class);

        verify(postRepository, never()).save(any());
    }

    // ---------- searchPublicPosts ----------

    @Test
    void searchPublicPosts_excludesPrivateGroupContentEvenForAnAuthenticatedMember() {
        CurrentUserContext.setForTests("member", List.of("USER"));
        Pageable pageable = PageRequest.of(0, 20);
        Post publicPost = existingPost("public", "author");
        Post privateGroupPost = existingPost("group-post", "author");
        privateGroupPost.setGroupId("private-group");
        when(postRepository.findByContentContainingIgnoreCaseAndPrivacy("hello", Privacy.PUBLIC, pageable))
                .thenReturn(new PageImpl<>(List.of(publicPost, privateGroupPost)));

        assertThat(postService.searchPublicPosts("hello", pageable).getContent()).containsExactly(publicPost);
    }

    @Test
    void searchPublicPosts_matchingQuery_delegatesToRepositoryWithPublicPrivacy() {
        Pageable pageable = PageRequest.of(0, 20);
        Post post = existingPost("post-1", "author-1");
        when(postRepository.findByContentContainingIgnoreCaseAndPrivacy("hello", Privacy.PUBLIC, pageable))
                .thenReturn(new PageImpl<>(List.of(post)));

        Page<Post> result = postService.searchPublicPosts("hello", pageable);

        assertThat(result.getContent()).containsExactly(post);
    }

    @Test
    void searchPublicPosts_blankQuery_throwsBadRequest() {
        Pageable pageable = PageRequest.of(0, 20);

        assertThatThrownBy(() -> postService.searchPublicPosts("   ", pageable))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void sharePost_noPrivacySpecified_defaultsToPublic() {
        CurrentUserContext.setForTests("sharer-1", List.of("USER"));
        noBlockBetween("author-1", "sharer-1");
        when(postRepository.findById("post-1")).thenReturn(Optional.of(existingPost("post-1", "author-1")));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        Post shared = postService.sharePost("post-1", new ShareRequest(null, null));

        assertThat(shared.getPrivacy()).isEqualTo(Privacy.PUBLIC);
    }

    @Test
    void mediaAccessFollowsCurrentPostPrivacyAndOwnerBinding() {
        var post=Post.builder().authorId("alice").privacy(Privacy.FRIENDS).build();
        when(postRepository.findOwnedMediaPosts("/api/media/x/content/x.png","alice")).thenReturn(List.of(post));
        friends("alice", "friend");
        assertThat(authenticatedMediaRead("friend")).isTrue();
        assertThat(authenticatedMediaRead("stranger")).isFalse();
        post.setPrivacy(Privacy.PRIVATE);
        assertThat(authenticatedMediaRead("friend")).isFalse();
        assertThat(authenticatedMediaRead("alice")).isTrue();
        assertThat(postService.canReadMedia("/api/media/x/content/x.png","mallory","stranger")).isFalse();
    }
    @Test
    void friendsReviewMediaAtPlaceIsReadableOnlyByFriendsWithoutBlock() {
        String url = "/api/media/r-1/content/media.jpg";
        var review = Post.builder().id("review").authorId("alice").privacy(Privacy.FRIENDS).mediaUrls(List.of(url)).build();
        when(postRepository.findOwnedMediaPosts(url, "alice")).thenReturn(List.of(review));
        var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "typedRelationships", relationships);
        when(relationships.get("alice", "friend"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
        when(relationships.get("alice", "stranger"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));
        when(relationships.get("alice", "blocked-friend"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(true, true));

        assertThat(postService.canReadMedia(url, "alice", "friend")).isTrue();
        // A stranger may read the review anonymously at the Place, but never its media.
        assertThat(postService.canReadMedia(url, "alice", "stranger")).isFalse();
        assertThat(postService.canReadMedia(url, "alice", "blocked-friend")).isFalse();
        assertThat(postService.canReadMedia(url, "alice", "")).isFalse();
        when(postRepository.isUnpublished("review")).thenReturn(true);
        assertThat(postService.canReadMedia(url, "alice", "friend")).isFalse();
    }

    @Test
    void mediaReferenceRewriteOnlyReplacesLegacyUrlsWithProtectedApiUrls() {
        String legacy = "http://storage.test/social-media/POST/alice/u-photo.png";
        when(postRepository.rewriteMediaUrl(legacy, "/api/media/m-1/content/media.png")).thenReturn(2);
        assertThat(postService.rewriteMediaReference(legacy, "/api/media/m-1/content/media.png")).isEqualTo(2);

        for (String[] invalid : new String[][]{
                {legacy, "http://storage.test/social-media/POST/other.png"},
                {legacy, "/api/media/m-1/content/alice.png"},
                {legacy, "/api/media/m-1/content/media.png?x=1"},
                {"/api/media/m-2/content/media.png", "/api/media/m-1/content/media.png"},
                {null, "/api/media/m-1/content/media.png"},
                {legacy, null}}) {
            assertThatThrownBy(() -> postService.rewriteMediaReference(invalid[0], invalid[1]))
                    .isInstanceOf(BadRequestException.class);
        }
        verify(postRepository, times(1)).rewriteMediaUrl(anyString(), anyString());
    }

    @Test
    void visiblePlaceCoverImageAllowsGuestWhilePrivatePostMediaDeniesGuest() {
        String coverUrl = "/api/media/place-cover-1/content/media.jpg";
        when(postRepository.existsVisiblePlaceCoverImage(coverUrl)).thenReturn(true);

        assertThat(postService.canReadMedia(coverUrl, "proposer", "stranger")).isTrue();
        assertThat(postService.canReadMedia(coverUrl, "proposer", "")).isTrue();
        assertThat(postService.canReadMedia(coverUrl, "proposer", null)).isTrue();

        String privateUrl = "/api/media/private-post-1/content/media.jpg";
        when(postRepository.existsVisiblePlaceCoverImage(privateUrl)).thenReturn(false);
        assertThat(postService.canReadMedia(privateUrl, "author", "")).isFalse();
        assertThat(postService.canReadMedia(privateUrl, "author", null)).isFalse();
        assertThat(postService.canReadMedia(privateUrl, "author", "stranger")).isFalse();
    }

    private boolean authenticatedMediaRead(String viewer) {
        return postService.canReadMedia("/api/media/x/content/x.png","alice",viewer);
    }

    // ---------- #226 2-way block on search & legacy posts + memoization ----------

    @Test
    void searchPublicPosts_passesCurrentUserAndHidesBlockedAuthorsWithMemoizedLookup_226() {
        CurrentUserContext.setForTests("viewer-1", List.of("USER"));
        Pageable pageable = PageRequest.of(0, 20);
        Post blocked1 = existingPost("p-blk-1", "blocked-author");
        Post blocked2 = existingPost("p-blk-2", "blocked-author");
        Post visible1 = existingPost("p-ok-1", "friendly-author");
        Post visible2 = existingPost("p-ok-2", "friendly-author");
        when(postRepository.findByContentContainingIgnoreCaseAndPrivacy("coffee", Privacy.PUBLIC, pageable))
                .thenReturn(new PageImpl<>(List.of(blocked1, blocked2, visible1, visible2)));
        when(typedRelationships.get("blocked-author", "viewer-1"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(true, false));
        when(typedRelationships.get("friendly-author", "viewer-1"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));

        Page<Post> result = postService.searchPublicPosts("coffee", pageable);

        assertThat(result.getContent()).containsExactly(visible1, visible2);
        verify(typedRelationships, times(1)).get("blocked-author", "viewer-1");
        verify(typedRelationships, times(1)).get("friendly-author", "viewer-1");
    }

    @Test
    void legacyPublicAndCustomPostsEnforceTwoWayBlockAndMemoizeInBatch_226() {
        Post pub1 = existingPost("pub-1", "author-1");
        Post pub2 = existingPost("pub-2", "author-1");
        Post custom = existingPost("custom-1", "author-1");
        custom.setPrivacy(Privacy.CUSTOM);
        custom.setCustomAudienceUserIds(List.of("blocked-viewer", "ok-viewer"));
        when(postRepository.findByIdIn(List.of("pub-1", "pub-2", "custom-1"))).thenReturn(List.of(pub1, pub2, custom));
        when(typedRelationships.get("author-1", "blocked-viewer"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(true, false));
        when(typedRelationships.get("author-1", "ok-viewer"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));

        assertThat(postService.getVisiblePostsByIds(List.of("pub-1", "pub-2", "custom-1"), "blocked-viewer")).isEmpty();
        verify(typedRelationships, times(1)).get("author-1", "blocked-viewer");

        assertThat(postService.getVisiblePostsByIds(List.of("pub-1", "pub-2", "custom-1"), "ok-viewer"))
                .containsExactly(pub1, pub2, custom);
        verify(typedRelationships, times(1)).get("author-1", "ok-viewer");
    }

    // ---------- #229 Fanpage post authorization ----------

    @Test
    void pagePost_updateDeletePinAuthorizeViaFanpageClientAndFailClosedOn503_229() {
        Post pagePost = existingPost("page-post-1", "original-admin");
        pagePost.setPageId("page-1");
        when(postRepository.findById("page-post-1")).thenReturn(Optional.of(pagePost));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        // Another current manager CAN update, pin, unpin, and delete
        CurrentUserContext.setForTests("co-manager", List.of("USER"));
        when(fanpageAuthorizationClient.canManagePosts("page-1", "co-manager")).thenReturn(true);
        assertThat(postService.updatePost("page-post-1", new UpdatePostRequest("Page edit", null, null, null, null)).getContent())
                .isEqualTo("Page edit");
        assertThat(postService.pinPost("page-post-1").isPinned()).isTrue();
        assertThat(postService.unpinPost("page-post-1").isPinned()).isFalse();
        postService.deletePost("page-post-1");
        verify(postRepository).delete(pagePost);

        // Removed original author CANNOT update, pin, or delete
        CurrentUserContext.setForTests("original-admin", List.of("USER"));
        when(fanpageAuthorizationClient.canManagePosts("page-1", "original-admin")).thenReturn(false);
        assertThatThrownBy(() -> postService.updatePost("page-post-1", new UpdatePostRequest("Stale edit", null, null, null, null)))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> postService.pinPost("page-post-1"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> postService.deletePost("page-post-1"))
                .isInstanceOf(ForbiddenException.class);

        // Downstream 503 fails closed with ServiceUnavailableException
        CurrentUserContext.setForTests("co-manager", List.of("USER"));
        when(fanpageAuthorizationClient.canManagePosts("page-1", "co-manager"))
                .thenThrow(new RuntimeException("fanpage-service down"));
        assertThatThrownBy(() -> postService.updatePost("page-post-1", new UpdatePostRequest("Edit", null, null, null, null)))
                .isInstanceOf(com.socialapp.common.exception.ServiceUnavailableException.class);
        assertThatThrownBy(() -> postService.pinPost("page-post-1"))
                .isInstanceOf(com.socialapp.common.exception.ServiceUnavailableException.class);
        assertThatThrownBy(() -> postService.deletePost("page-post-1"))
                .isInstanceOf(com.socialapp.common.exception.ServiceUnavailableException.class);
    }

    // ---------- #230 Uniform 404 on unreadable legacy update ----------

    @Test
    void updatePost_unreadablePrivateOrBlockedPostReturnsUniformNotFound_230() {
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        Post privatePost = existingPost("priv-1", "author-1");
        privatePost.setPrivacy(Privacy.PRIVATE);
        when(postRepository.findById("priv-1")).thenReturn(Optional.of(privatePost));

        assertThatThrownBy(() -> postService.updatePost("priv-1", new UpdatePostRequest("hack", null, null, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);

        Post blockedPublic = existingPost("pub-blk", "author-1");
        when(postRepository.findById("pub-blk")).thenReturn(Optional.of(blockedPublic));
        when(typedRelationships.get("author-1", "stranger"))
                .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(true, false));

        assertThatThrownBy(() -> postService.updatePost("pub-blk", new UpdatePostRequest("hack", null, null, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(postRepository, never()).save(any());
    }

    // ---------- #234 Typed projection on batch & author endpoints ----------

    @Test
    void projectPosts_enrichesTypedReviewAndShareWhilePreservingLegacyFields_234() {
        var typedRepo = mock(com.socialapp.post.repository.PlaceLinkedPostRepository.class);
        var displayNameClient = mock(com.socialapp.post.client.PostAuthorDisplayNameClient.class);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "placeLinkedPosts", typedRepo);
        org.springframework.test.util.ReflectionTestUtils.setField(postService, "authorDisplayNames", displayNameClient);

        Post reviewPost = existingPost("rev-1", "author-1");
        reviewPost.setContent("Great coffee");
        reviewPost.setReactionCount(7);
        reviewPost.setCommentCount(3);
        Post sharePost = existingPost("shr-1", "author-2");
        sharePost.setContent("Check-in");
        Post legacyPost = existingPost("leg-1", "author-3");
        legacyPost.setPageId("page-9");

        var now = java.time.Instant.parse("2026-12-18T10:00:00Z");
        java.util.Map<String, Object> revMeta = new java.util.HashMap<>();
        revMeta.put("id", "rev-1");
        revMeta.put("post_type", "REVIEW");
        revMeta.put("place_id", "place-1");
        revMeta.put("publish_status", "PUBLISHED");
        revMeta.put("published_at", java.sql.Timestamp.from(now));
        revMeta.put("author_score", 5);
        revMeta.put("effective_edits", 1);
        revMeta.put("effective_version", 2L);

        java.util.Map<String, Object> shrMeta = new java.util.HashMap<>();
        shrMeta.put("id", "shr-1");
        shrMeta.put("post_type", "SHARE");
        shrMeta.put("place_id", "place-2");
        shrMeta.put("publish_status", "PUBLISHED");
        shrMeta.put("published_at", java.sql.Timestamp.from(now));
        shrMeta.put("effective_edits", 0);
        shrMeta.put("effective_version", 1L);

        when(typedRepo.findTypedMetadataByIds(List.of("rev-1", "shr-1", "leg-1")))
                .thenReturn(java.util.Map.of("rev-1", revMeta, "shr-1", shrMeta));
        when(typedRepo.attributesByReviewIds(List.of("rev-1")))
                .thenReturn(java.util.Map.of("rev-1", List.of(new com.socialapp.post.dto.PostView.ReviewAttributeView("wifi", 5))));
        var reply = new com.socialapp.post.dto.FanpageReviewReplyResponse(
                "rep-1", "rev-1", "place-1", "fp-1", "Cafe Official", true, "Thanks!", now, now);
        when(typedRepo.fanpageRepliesByReviewIds(List.of("rev-1")))
                .thenReturn(java.util.Map.of("rev-1", List.of(reply)));
        when(typedRepo.interactivePlaceIds(any())).thenReturn(java.util.Set.of("place-1"));
        when(displayNameClient.getDisplayNames("author-1,author-2"))
                .thenReturn(java.util.Map.of("author-1", "Minh Anh", "author-2", "Gia Bảo"));

        var views = postService.projectPosts(List.of(reviewPost, sharePost, legacyPost), "viewer-1");

        assertThat(views).hasSize(3);
        var rv = views.get(0);
        assertThat(rv.id()).isEqualTo("rev-1");
        assertThat(rv.postId()).isEqualTo("rev-1");
        assertThat(rv.postType()).isEqualTo("REVIEW");
        assertThat(rv.placeId()).isEqualTo("place-1");
        assertThat(rv.publishStatus()).isEqualTo("PUBLISHED");
        assertThat(rv.version()).isEqualTo(2L);
        assertThat(rv.editCount()).isEqualTo(1);
        assertThat(rv.reactionCount()).isEqualTo(7);
        assertThat(rv.commentCount()).isEqualTo(3);
        assertThat(rv.author().id()).isEqualTo("author-1");
        assertThat(rv.author().displayName()).isEqualTo("Minh Anh");
        assertThat(rv.review().authorScore()).isEqualTo(5);
        assertThat(rv.review().attributes()).containsExactly(new com.socialapp.post.dto.PostView.ReviewAttributeView("wifi", 5));
        assertThat(rv.fanpageReplies()).containsExactly(reply);
        assertThat(rv.permissions().canRate()).isTrue();
        assertThat(rv.permissions().canComment()).isTrue();

        var sv = views.get(1);
        assertThat(sv.postType()).isEqualTo("SHARE");
        assertThat(sv.placeId()).isEqualTo("place-2");
        assertThat(sv.review()).isNull();
        assertThat(sv.fanpageReplies()).isNull();
        assertThat(sv.permissions().canComment()).isFalse(); // place-2 not in interactivePlaces
        assertThat(sv.permissions().canRate()).isFalse();
        assertThat(sv.author().displayName()).isEqualTo("Gia Bảo");

        var lv = views.get(2);
        assertThat(lv.id()).isEqualTo("leg-1");
        assertThat(lv.pageId()).isEqualTo("page-9");
        assertThat(lv.postType()).isNull();
        assertThat(lv.placeId()).isNull();
        assertThat(lv.review()).isNull();
    }

    // ---------- #236 Comment count decrement ----------

    @Test
    void decrementCommentCount_decrementsAndFloorsAtZero_236() {
        Post post = existingPost("post-1", "author-1");
        post.setCommentCount(2);
        when(postRepository.findById("post-1")).thenReturn(Optional.of(post));

        postService.decrementCommentCount("post-1", 1);
        assertThat(post.getCommentCount()).isEqualTo(1);

        postService.decrementCommentCount("post-1", 5);
        assertThat(post.getCommentCount()).isZero();
        verify(postRepository, times(2)).save(post);
    }

}
