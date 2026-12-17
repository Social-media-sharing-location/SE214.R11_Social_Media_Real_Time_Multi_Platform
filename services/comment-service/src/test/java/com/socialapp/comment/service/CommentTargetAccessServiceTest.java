package com.socialapp.comment.service;

import com.socialapp.comment.client.PostAccessClient;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CommentTargetAccessServiceTest {

    private static final ContentAccessResponse MISSING = new ContentAccessResponse(false, false, null);
    private static final ContentAccessResponse HIDDEN = new ContentAccessResponse(true, false, null);
    private static final ContentAccessResponse READABLE = new ContentAccessResponse(true, true, null);

    private PostAccessClient posts;
    private CommentTargetAccessService service;

    @BeforeEach
    void setUp() {
        posts = mock(PostAccessClient.class);
        service = new CommentTargetAccessService(posts);
    }

    /** Reels/Stories were removed from SE214 P0: legacy targets must read as "not found". */
    @ParameterizedTest
    @EnumSource(value = TargetType.class, names = {"REEL", "STORY"})
    void retiredTargets_areTreatedAsMissing(TargetType type) {
        assertThatThrownBy(() -> service.requireReadable(type, "legacy-1", "viewer-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.requireInteractive(type, "legacy-1", "viewer-1"))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(posts);
    }

    @Test
    void hiddenTarget_looksExactlyLikeAMissingOne() {
        when(posts.checkRead("friends-review", "stranger")).thenReturn(HIDDEN);
        when(posts.checkRead("missing", "stranger")).thenReturn(MISSING);

        assertThatThrownBy(() -> service.requireReadable(TargetType.POST, "friends-review", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Comment target not found");
        assertThatThrownBy(() -> service.requireReadable(TargetType.POST, "missing", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Comment target not found");
    }

    @Test
    void hiddenTarget_rejectsInteractionInSingleRpcWithoutCallingCheckRead() {
        when(posts.check("friends-review", "stranger")).thenReturn(MISSING);

        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "friends-review", "stranger"))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(posts).check("friends-review", "stranger");
        verify(posts, never()).checkRead(any(), any());
    }

    @Test
    void readableButClosedOrBlockedTarget_isForbiddenForNewComments() {
        when(posts.checkRead("closed", "friend")).thenReturn(READABLE);
        when(posts.check("closed", "friend")).thenReturn(new ContentAccessResponse(true, false, "owner"));

        assertThatCode(() -> service.requireReadable(TargetType.POST, "closed", "friend")).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "closed", "friend"))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void readableButPermanentlyClosedPlaceTarget_throwsPlaceClosedConflictForNewComments() {
        when(posts.checkRead("closed-place-post", "friend")).thenReturn(READABLE);
        when(posts.check("closed-place-post", "friend")).thenReturn(
                new ContentAccessResponse(true, false, "owner", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        assertThatCode(() -> service.requireReadable(TargetType.POST, "closed-place-post", "friend"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "closed-place-post", "friend"))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED);
                    assertThat(ex.getMessage()).isEqualTo("Place is closed and no longer accepts new comments");
                });
    }

    @Test
    void interactiveTarget_returnsTheServerSideOwnerInSingleRpc() {
        when(posts.check("post-1", "friend")).thenReturn(new ContentAccessResponse(true, true, "owner"));

        assertThat(service.requireInteractive(TargetType.POST, "post-1", "friend").ownerId()).isEqualTo("owner");
        verify(posts, never()).checkRead(any(), any());
    }

    @Test
    void guestViewer_isSentAsBlankId() {
        when(posts.checkRead("public", "")).thenReturn(READABLE);

        service.requireReadable(TargetType.POST, "public", null);

        verify(posts).checkRead("public", "");
    }

    @Test
    void downstreamCircuitBreakerOrNullResponseMapsToServiceUnavailable() {
        when(posts.check("post-1", "viewer"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.", new RuntimeException("timeout")));
        when(posts.checkRead("post-1", "viewer")).thenReturn(null);

        assertThatThrownBy(() -> service.requireInteractive(TargetType.POST, "post-1", "viewer"))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThatThrownBy(() -> service.requireReadable(TargetType.POST, "post-1", "viewer"))
                .isInstanceOf(ServiceUnavailableException.class);
    }
}
