package com.socialapp.reaction.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.reaction.client.CommentAccessClient;
import com.socialapp.reaction.client.PostAccessClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReactionTargetAccessServiceTest {

    private static final ContentAccessResponse READABLE = new ContentAccessResponse(true, true, null);
    private static final ContentAccessResponse HIDDEN = new ContentAccessResponse(true, false, null);

    private PostAccessClient posts;
    private CommentAccessClient comments;
    private ReactionTargetAccessService service;

    @BeforeEach
    void setUp() {
        posts = mock(PostAccessClient.class);
        comments = mock(CommentAccessClient.class);
        service = new ReactionTargetAccessService(posts, comments);
    }

    /** Reels/Stories were removed from SE214 P0: legacy targets must read as "not found". */
    @ParameterizedTest
    @EnumSource(value = TargetType.class, names = {"REEL", "STORY"})
    void retiredTargets_areTreatedAsMissing(TargetType type) {
        assertThatThrownBy(() -> service.requireReadable(type, "legacy-1", "viewer-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.requireInteractive(type, "legacy-1", "viewer-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(posts, comments);
    }

    @Test
    void postOnClosedPlace_staysReadableForHistoryAndThrowsPlaceClosedForNewReactions() {
        when(posts.checkRead("closed-post-1", "viewer-1")).thenReturn(READABLE);
        when(posts.check("closed-post-1", "viewer-1")).thenReturn(
                new ContentAccessResponse(true, false, "post-author", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        assertThatCode(() -> service.requireReadable(TargetType.POST, "closed-post-1", "viewer-1"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "closed-post-1", "viewer-1"))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED));
        verifyNoInteractions(comments);
    }

    @Test
    void commentOnClosedPlace_staysReadableForHistoryAndThrowsPlaceClosedForNewReactions() {
        when(comments.checkRead("closed-comment-1", "viewer-1")).thenReturn(READABLE);
        when(comments.check("closed-comment-1", "viewer-1")).thenReturn(
                new ContentAccessResponse(true, false, "comment-author", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        assertThatCode(() -> service.requireReadable(TargetType.COMMENT, "closed-comment-1", "viewer-1"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireInteractive(TargetType.COMMENT, "closed-comment-1", "viewer-1"))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED));
        verifyNoInteractions(posts);
    }

    @Test
    void blockedTarget_remainsForbiddenForNewReactions() {
        when(posts.checkRead("legacy-post-1", "blocked-viewer")).thenReturn(READABLE);
        when(posts.check("legacy-post-1", "blocked-viewer"))
                .thenReturn(new ContentAccessResponse(true, false, "post-author"));

        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "legacy-post-1", "blocked-viewer"))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void hiddenTarget_returnsNotFoundWithoutCallingInteractiveCheck() {
        when(posts.checkRead("friends-post", "stranger")).thenReturn(HIDDEN);
        when(comments.checkRead("friends-comment", "stranger")).thenReturn(HIDDEN);

        assertThatThrownBy(() -> service.requireReadable(TargetType.POST, "friends-post", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "friends-post", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.requireInteractive(TargetType.COMMENT, "friends-comment", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(posts, never()).check(any(), any());
        verify(comments, never()).check(any(), any());
    }

    @Test
    void interactiveTarget_returnsOwnerId() {
        when(posts.checkRead("post-1", "viewer-1")).thenReturn(READABLE);
        when(posts.check("post-1", "viewer-1")).thenReturn(new ContentAccessResponse(true, true, "post-owner"));

        assertThat(service.requireInteractive(TargetType.POST, "post-1", "viewer-1").ownerId())
                .isEqualTo("post-owner");
    }
}
