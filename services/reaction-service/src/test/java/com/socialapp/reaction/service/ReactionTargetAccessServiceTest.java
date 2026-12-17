package com.socialapp.reaction.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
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
    private static final ContentAccessResponse MISSING = new ContentAccessResponse(false, false, null);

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
    void postOnClosedPlace_staysReadableForHistoryAndThrowsPlaceClosedInSingleRpc() {
        when(posts.checkRead("closed-post-1", "viewer-1")).thenReturn(READABLE);
        when(posts.check("closed-post-1", "viewer-1")).thenReturn(
                new ContentAccessResponse(true, false, "post-author", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        assertThatCode(() -> service.requireReadable(TargetType.POST, "closed-post-1", "viewer-1"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "closed-post-1", "viewer-1"))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED);
                    assertThat(ex.getMessage()).isEqualTo("Place is closed and no longer accepts new interactions");
                });
        verify(posts).checkRead("closed-post-1", "viewer-1");
        verify(posts).check("closed-post-1", "viewer-1");
        verifyNoInteractions(comments);
    }

    @Test
    void commentOnClosedPlace_staysReadableForHistoryAndThrowsPlaceClosedInSingleRpc() {
        when(comments.checkRead("closed-comment-1", "viewer-1")).thenReturn(READABLE);
        when(comments.check("closed-comment-1", "viewer-1")).thenReturn(
                new ContentAccessResponse(true, false, "comment-author", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        assertThatCode(() -> service.requireReadable(TargetType.COMMENT, "closed-comment-1", "viewer-1"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireInteractive(TargetType.COMMENT, "closed-comment-1", "viewer-1"))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED);
                    assertThat(ex.getMessage()).isEqualTo("Place is closed and no longer accepts new interactions");
                });
        verify(comments).checkRead("closed-comment-1", "viewer-1");
        verify(comments).check("closed-comment-1", "viewer-1");
        verifyNoInteractions(posts);
    }

    @Test
    void blockedTarget_remainsForbiddenForNewReactionsWithoutExtraReadRpc() {
        when(posts.check("legacy-post-1", "blocked-viewer"))
                .thenReturn(new ContentAccessResponse(true, false, "post-author"));

        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "legacy-post-1", "blocked-viewer"))
                .isInstanceOf(ForbiddenException.class);
        verify(posts, never()).checkRead(any(), any());
    }

    @Test
    void hiddenTarget_returnsNotFoundInSingleRpc() {
        when(posts.checkRead("friends-post", "stranger")).thenReturn(HIDDEN);
        when(posts.check("friends-post", "stranger")).thenReturn(MISSING);
        when(comments.check("friends-comment", "stranger")).thenReturn(MISSING);

        assertThatThrownBy(() -> service.requireReadable(TargetType.POST, "friends-post", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "friends-post", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.requireInteractive(TargetType.COMMENT, "friends-comment", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(comments, never()).checkRead(any(), any());
    }

    @Test
    void interactiveTarget_returnsOwnerIdWithoutCallingCheckRead() {
        when(posts.check("post-1", "viewer-1")).thenReturn(new ContentAccessResponse(true, true, "post-owner"));

        assertThat(service.requireInteractive(TargetType.POST, "post-1", "viewer-1").ownerId())
                .isEqualTo("post-owner");
        verify(posts, never()).checkRead(any(), any());
    }

    @Test
    void isVisibleForSaved_activeReadablePost_returnsTrue() {
        when(posts.check("post-1", "viewer-1")).thenReturn(new ContentAccessResponse(true, true, "post-owner"));

        assertThat(service.isVisibleForSaved(TargetType.POST, "post-1", "viewer-1")).isTrue();
        verify(posts, never()).checkRead(any(), any());
    }

    @Test
    void isVisibleForSaved_permanentlyClosedPlacePost_returnsTrueForHistory() {
        when(posts.check("closed-post-1", "viewer-1")).thenReturn(
                new ContentAccessResponse(true, false, "post-owner", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        assertThat(service.isVisibleForSaved(TargetType.POST, "closed-post-1", "viewer-1")).isTrue();
    }

    @Test
    void isVisibleForSaved_blockedLegacyPost_returnsFalse() {
        when(posts.check("legacy-post-1", "blocked-viewer"))
                .thenReturn(new ContentAccessResponse(true, false, "post-owner"));

        assertThat(service.isVisibleForSaved(TargetType.POST, "legacy-post-1", "blocked-viewer")).isFalse();
    }

    @Test
    void isVisibleForSaved_unfriendedOrHiddenOrFriendsReviewOutsider_returnsFalse() {
        when(posts.check("friends-review-1", "outsider")).thenReturn(MISSING);

        assertThat(service.isVisibleForSaved(TargetType.POST, "friends-review-1", "outsider")).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = TargetType.class, names = {"REEL", "STORY"})
    void isVisibleForSaved_legacyReelAndStory_returnsFalseWithoutRpc(TargetType type) {
        assertThat(service.isVisibleForSaved(type, "legacy-1", "viewer-1")).isFalse();
        verifyNoInteractions(posts, comments);
    }

    @Test
    void downstreamFailureMapsToServiceUnavailableInsteadOf500() {
        when(posts.check("post-1", "viewer-1")).thenThrow(new IllegalStateException("post-service timeout"));
        when(comments.checkRead("comment-1", "viewer-1")).thenReturn(null);

        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "post-1", "viewer-1"))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThatThrownBy(() -> service.requireReadable(TargetType.COMMENT, "comment-1", "viewer-1"))
                .isInstanceOf(ServiceUnavailableException.class);
    }
}
