package com.socialapp.comment.service;

import com.socialapp.comment.dto.CreateCommentRequest;
import com.socialapp.comment.dto.UpdateCommentRequest;
import com.socialapp.comment.entity.Comment;
import com.socialapp.comment.repository.CommentRepository;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.event.CommentCreatedEvent;
import com.socialapp.common.event.CommentDeletedEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Mockito;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for CommentService. Kafka publishing is mocked; CurrentUserContext
 * is set/cleared per test via the test-support seam in common-lib rather than a
 * real HTTP request. Target authorization and owner IDs are supplied by the
 * mocked access-service seam rather than by direct HTTP calls in these tests.
 */
@ExtendWith(MockitoExtension.class)
class CommentServiceTest {

    @Mock
    private CommentRepository commentRepository;
    @Mock
    private CommentTargetAccessService targetAccessService;
    @Mock
    private CommentBlockGuard blockGuard;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private CommentService commentService;

    @BeforeEach
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        commentService = new CommentService(commentRepository, kafkaTemplate, targetAccessService);
        lenient().when(targetAccessService.requireInteractive(any(), any(), any()))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner-1"));

        org.springframework.test.util.ReflectionTestUtils.setField(commentService, "blockGuard", blockGuard);
    }

    @AfterEach
    void clearUser() {
        CurrentUserContext.clearForTests();
    }

    private Comment existingComment(String id, String authorId, String targetId) {
        return Comment.builder()
                .id(id)
                .targetType(TargetType.POST)
                .targetId(targetId)
                .authorId(authorId)
                .targetOwnerId("target-owner-1")
                .content("original content")
                .build();
    }

    @Test
    void createComment_topLevel_savesAndPublishesEvent() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreateCommentRequest request =
                new CreateCommentRequest(TargetType.POST, "post-1", "post-owner-1", "Nice post!", null);
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        Comment saved = commentService.createComment(request);

        assertThat(saved.getAuthorId()).isEqualTo("author-1");
        assertThat(saved.getTargetOwnerId()).isEqualTo("post-owner-1");
        assertThat(saved.getTargetType()).isEqualTo(TargetType.POST);
        assertThat(saved.getTargetId()).isEqualTo("post-1");
        assertThat(saved.getParentCommentId()).isNull();

        ArgumentCaptor<CommentCreatedEvent> captor = ArgumentCaptor.forClass(CommentCreatedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.COMMENT_CREATED), eq(saved.getId()), captor.capture());
        CommentCreatedEvent event = captor.getValue();
        assertThat(event.commentId()).isEqualTo(saved.getId());
        assertThat(event.targetType()).isEqualTo("POST");
        assertThat(event.targetId()).isEqualTo("post-1");
        assertThat(event.authorId()).isEqualTo("author-1");
        assertThat(event.targetOwnerId()).isEqualTo("post-owner-1");
        assertThat(event.parentCommentId()).isNull();
    }

    @Test
    void createComment_profaneContent_throwsBadRequestAndNeverSaves() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        CreateCommentRequest request =
                new CreateCommentRequest(TargetType.POST, "post-1", "post-owner-1", "you fucking idiot", null);

        assertThatThrownBy(() -> commentService.createComment(request))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void createComment_reply_setsParentCommentIdOnEntityAndEvent() {
        CurrentUserContext.setForTests("author-2", List.of("USER"));
        CreateCommentRequest request = new CreateCommentRequest(
                TargetType.POST, "post-1", "post-owner-1", "A reply", "parent-comment-1");
        when(commentRepository.findByIdAndDeletedFalse("parent-comment-1"))
                .thenReturn(Optional.of(existingComment("parent-comment-1", "parent-author", "post-1")));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        Comment saved = commentService.createComment(request);

        assertThat(saved.getParentCommentId()).isEqualTo("parent-comment-1");

        ArgumentCaptor<CommentCreatedEvent> captor = ArgumentCaptor.forClass(CommentCreatedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.COMMENT_CREATED), eq(saved.getId()), captor.capture());
        assertThat(captor.getValue().parentCommentId()).isEqualTo("parent-comment-1");
        assertThat(captor.getValue().parentAuthorId()).isEqualTo("parent-author");
    }

    @Test
    void createComment_missingTargetType_throwsBadRequest() {
        CreateCommentRequest request = new CreateCommentRequest(null, "post-1", "post-owner-1", "content", null);

        assertThatThrownBy(() -> commentService.createComment(request))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void createComment_blankTargetId_throwsBadRequest() {
        CreateCommentRequest request = new CreateCommentRequest(TargetType.POST, "  ", "post-owner-1", "content", null);

        assertThatThrownBy(() -> commentService.createComment(request))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void createComment_nullTargetId_throwsBadRequest() {
        CreateCommentRequest request = new CreateCommentRequest(TargetType.POST, null, "post-owner-1", "content", null);

        assertThatThrownBy(() -> commentService.createComment(request))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void createComment_withoutClientOwner_takesOwnerFromPostService() {
        CurrentUserContext.setForTests("reader-1", List.of("USER"));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        Comment saved = commentService.createComment(
                new CreateCommentRequest(TargetType.POST, "review-1", null, "Helpful review", null));

        assertThat(saved.getTargetOwnerId()).isEqualTo("post-owner-1");
    }

    @Test
    void createComment_forgedClientOwner_isIgnored() {
        CurrentUserContext.setForTests("reader-1", List.of("USER"));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        Comment saved = commentService.createComment(
                new CreateCommentRequest(TargetType.POST, "post-1", "someone-else", "Hi", null));

        assertThat(saved.getTargetOwnerId()).isEqualTo("post-owner-1");
    }

    @Test
    void createComment_unauthenticated_rejectedBeforeAccessCheck() {
        assertThatThrownBy(() -> commentService.createComment(
                new CreateCommentRequest(TargetType.POST, "post-1", null, "guest comment", null)))
                .isInstanceOf(UnauthorizedException.class);

        verify(targetAccessService, never()).requireInteractive(any(), any(), any());
        verify(commentRepository, never()).save(any());
    }

    @Test
    void createComment_blockedOrClosedTarget_rejectedWithoutSaveOrEvent() {
        CurrentUserContext.setForTests("blocked-user", List.of("USER"));
        when(targetAccessService.requireInteractive(TargetType.POST, "post-1", "blocked-user"))
                .thenThrow(new ForbiddenException("no new comments"));

        assertThatThrownBy(() -> commentService.createComment(
                new CreateCommentRequest(TargetType.POST, "post-1", null, "after block", null)))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void createComment_replyOnClosedPlacePost_rejectedWithPlaceClosedWithoutSaveOrEvent() {
        CurrentUserContext.setForTests("viewer-1", List.of("USER"));
        when(targetAccessService.requireInteractive(TargetType.POST, "closed-post-1", "viewer-1"))
                .thenThrow(new com.socialapp.common.exception.ConflictException(
                        ContentAccessResponse.DENIAL_PLACE_CLOSED, "Place closed"));

        assertThatThrownBy(() -> commentService.createComment(
                new CreateCommentRequest(TargetType.POST, "closed-post-1", "post-owner-1", "reply after close", "parent-1")))
                .isInstanceOfSatisfying(com.socialapp.common.exception.ConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED));

        verify(commentRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void updateComment_onClosedPlacePost_rejectedWithPlaceClosedWithoutSave() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Comment comment = existingComment("comment-1", "author-1", "closed-post-1");
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));
        when(targetAccessService.requireInteractive(TargetType.POST, "closed-post-1", "author-1"))
                .thenThrow(new com.socialapp.common.exception.ConflictException(
                        ContentAccessResponse.DENIAL_PLACE_CLOSED, "Place closed"));

        assertThatThrownBy(() -> commentService.updateComment("comment-1", new UpdateCommentRequest("edited after close")))
                .isInstanceOfSatisfying(com.socialapp.common.exception.ConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED));

        verify(commentRepository, never()).save(any());
    }

    @Test
    void reactionAccess_onCommentAtClosedPlace_propagatesPlaceClosedDenialCode() {
        Comment comment = existingComment("comment-1", "comment-author", "closed-post-1");
        when(commentRepository.findByIdAndDeletedFalse("comment-1")).thenReturn(Optional.of(comment));
        when(targetAccessService.check(TargetType.POST, "closed-post-1", "viewer-1"))
                .thenReturn(new ContentAccessResponse(true, false, "post-owner-1", ContentAccessResponse.DENIAL_PLACE_CLOSED));

        ContentAccessResponse access = commentService.reactionAccess("comment-1", "viewer-1");

        assertThat(access.exists()).isTrue();
        assertThat(access.accessible()).isFalse();
        assertThat(access.ownerId()).isEqualTo("comment-author");
        assertThat(access.denialCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED);
    }

    @Test
    void reactionReadAccess_onCommentAtClosedPlace_keepsHistoryReadableWithoutOwnerId() {
        Comment comment = existingComment("comment-1", "comment-author", "closed-post-1");
        when(commentRepository.findByIdAndDeletedFalse("comment-1")).thenReturn(Optional.of(comment));
        when(targetAccessService.checkRead(TargetType.POST, "closed-post-1", "viewer-1"))
                .thenReturn(new ContentAccessResponse(true, true, null));

        ContentAccessResponse access = commentService.reactionReadAccess("comment-1", "viewer-1");

        assertThat(access.exists()).isTrue();
        assertThat(access.accessible()).isTrue();
        assertThat(access.ownerId()).isNull();
    }

    @Test
    void reactionAccess_onCommentWithUnreadableParent_returnsMissingWithoutOwnerId() {
        Comment comment = existingComment("comment-1", "comment-author", "friends-post-1");
        when(commentRepository.findByIdAndDeletedFalse("comment-1")).thenReturn(Optional.of(comment));
        when(targetAccessService.check(TargetType.POST, "friends-post-1", "stranger"))
                .thenReturn(new ContentAccessResponse(false, false, null));

        ContentAccessResponse access = commentService.reactionAccess("comment-1", "stranger");

        assertThat(access.exists()).isFalse();
        assertThat(access.accessible()).isFalse();
        assertThat(access.ownerId()).isNull();
    }

    @Test
    void getTopLevelComments_readableClosedTarget_stillReturnsHistory() {
        CurrentUserContext.setForTests("friend-1", List.of("USER"));
        Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        Comment old = existingComment("old-1", "friend-1", "closed-post");
        when(commentRepository.findByTargetTypeAndTargetIdAndParentCommentIdIsNullAndDeletedFalseOrderByCreatedAtDesc(
                TargetType.POST, "closed-post", pageable)).thenReturn(new PageImpl<>(List.of(old)));

        assertThat(commentService.getTopLevelComments(TargetType.POST, "closed-post", pageable).getContent())
                .containsExactly(old);
        verify(targetAccessService).requireReadable(TargetType.POST, "closed-post", "friend-1");
        verify(targetAccessService, never()).requireInteractive(any(), any(), any());
    }

    @Test
    void createComment_blankContent_throwsBadRequest() {
        CreateCommentRequest request = new CreateCommentRequest(TargetType.POST, "post-1", "post-owner-1", "   ", null);

        assertThatThrownBy(() -> commentService.createComment(request))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void createComment_parentOnDifferentTarget_rejectedWithoutSaveOrEvent() {
        CurrentUserContext.setForTests("author-2", List.of("USER"));
        when(commentRepository.findByIdAndDeletedFalse("parent-1"))
                .thenReturn(Optional.of(existingComment("parent-1", "parent-author", "other-post")));
        CreateCommentRequest request = new CreateCommentRequest(
                TargetType.POST, "post-1", "post-owner-1", "cross-target reply", "parent-1");

        assertThatThrownBy(() -> commentService.createComment(request)).isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void createComment_privateTargetAfterPermissionRevoked_rejectedWithoutSaveOrEvent() {
        CurrentUserContext.setForTests("former-friend", List.of("USER"));
        Mockito.doThrow(new ResourceNotFoundException("Comment target not found"))
                .when(targetAccessService).requireInteractive(TargetType.POST, "post-1", "former-friend");

        assertThatThrownBy(() -> commentService.createComment(new CreateCommentRequest(
                TargetType.POST, "post-1", "post-owner-1", "late comment", null)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(commentRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void getTopLevelComments_privateTargetAfterPermissionRevoked_doesNotReadComments() {
        CurrentUserContext.setForTests("former-friend", List.of("USER"));
        Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        Mockito.doThrow(new ResourceNotFoundException("Comment target not found"))
                .when(targetAccessService).requireReadable(TargetType.POST, "post-1", "former-friend");

        assertThatThrownBy(() -> commentService.getTopLevelComments(TargetType.POST, "post-1", pageable))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(commentRepository, never()).findByTargetTypeAndTargetIdAndParentCommentIdIsNullAndDeletedFalseOrderByCreatedAtDesc(
                any(), any(), any());
    }

    @Test
    void getReplies_privateParentAfterPermissionRevoked_doesNotReadReplies() {
        CurrentUserContext.setForTests("former-friend", List.of("USER"));
        when(commentRepository.findByIdAndDeletedFalse("parent-1"))
                .thenReturn(Optional.of(existingComment("parent-1", "author-1", "post-1")));
        Mockito.doThrow(new ResourceNotFoundException("Comment target not found"))
                .when(targetAccessService).requireReadable(TargetType.POST, "post-1", "former-friend");

        assertThatThrownBy(() -> commentService.getReplies("parent-1", org.springframework.data.domain.PageRequest.of(0, 20)))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(commentRepository, never())
                .findByParentCommentIdAndTargetTypeAndTargetIdAndDeletedFalseOrderByCreatedAtAsc(any(), any(), any(), any());
    }

    @Test
    void getReplies_accessibleParentQueriesOnlyItsMatchingTarget() {
        CurrentUserContext.setForTests("friend-1", List.of("USER"));
        Comment parent = existingComment("parent-1", "author-1", "post-1");
        Comment reply = existingComment("reply-1", "friend-1", "post-1");
        when(commentRepository.findByIdAndDeletedFalse("parent-1")).thenReturn(Optional.of(parent));
        when(commentRepository.findByParentCommentIdAndTargetTypeAndTargetIdAndDeletedFalseOrderByCreatedAtAsc(
                eq("parent-1"), eq(TargetType.POST), eq("post-1"), any()))
                .thenReturn(new PageImpl<>(List.of(reply)));

        var page = commentService.getReplies("parent-1", org.springframework.data.domain.PageRequest.of(0, 20));

        assertThat(page.getContent()).containsExactly(reply);
        verify(targetAccessService).requireReadable(TargetType.POST, "post-1", "friend-1");
    }

    @Test
    void createComment_nullContent_throwsBadRequest() {
        CreateCommentRequest request = new CreateCommentRequest(TargetType.POST, "post-1", "post-owner-1", null, null);

        assertThatThrownBy(() -> commentService.createComment(request))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void removeForModeration_existingComment_softDeletesItAndEmitsCommentDeletedEventOnce_236() {
        Comment comment = existingComment("c-1", "author-1", "post-1");
        when(commentRepository.findById("c-1")).thenReturn(Optional.of(comment));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        commentService.removeForModeration("c-1");
        // Second moderation call is idempotent and must not emit a duplicate decrement event
        commentService.removeForModeration("c-1");

        assertThat(comment.isDeleted()).isTrue();
        verify(commentRepository, Mockito.times(1)).save(comment);
        ArgumentCaptor<CommentDeletedEvent> captor = ArgumentCaptor.forClass(CommentDeletedEvent.class);
        verify(kafkaTemplate, Mockito.times(1)).send(eq(KafkaTopics.COMMENT_DELETED), eq("c-1"), captor.capture());
        assertThat(captor.getValue().targetType()).isEqualTo("POST");
        assertThat(captor.getValue().targetId()).isEqualTo("post-1");
        assertThat(captor.getValue().parentCommentId()).isNull();
        assertThat(captor.getValue().decrementCount()).isEqualTo(1);
    }

    @Test
    void removeForModeration_missingComment_isNoOp() {
        when(commentRepository.findById("missing")).thenReturn(Optional.empty());

        commentService.removeForModeration("missing");

        verify(commentRepository, never()).save(any());
    }

    @Test
    void updateComment_byAuthor_updatesContent() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Comment comment = existingComment("comment-1", "author-1", "post-1");
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        Comment updated = commentService.updateComment("comment-1", new UpdateCommentRequest("edited content"));

        assertThat(updated.getContent()).isEqualTo("edited content");
        assertThat(updated.getUpdatedAt()).isNotNull();
        verify(targetAccessService).requireInteractive(TargetType.POST, "post-1", "author-1");
    }

    @Test
    void updateComment_afterBlockOrPlaceClosure_isRejectedAndKeepsOriginal() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Comment comment = existingComment("comment-1", "author-1", "post-1");
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));
        when(targetAccessService.requireInteractive(TargetType.POST, "post-1", "author-1"))
                .thenThrow(new ForbiddenException("no new comments"));

        assertThatThrownBy(() -> commentService.updateComment("comment-1", new UpdateCommentRequest("edit")))
                .isInstanceOf(ForbiddenException.class);

        assertThat(comment.getContent()).isEqualTo("original content");
        verify(commentRepository, never()).save(any());
    }

    @Test
    void updateComment_editingInProfanity_throwsBadRequestAndNeverSaves() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        when(commentRepository.findById("c-1")).thenReturn(Optional.of(existingComment("c-1", "author-1", "post-1")));

        assertThatThrownBy(() -> commentService.updateComment("c-1", new UpdateCommentRequest("you bitch")))
                .isInstanceOf(BadRequestException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void updateComment_byNonAuthor_throwsForbiddenAndNeverSaves() {
        CurrentUserContext.setForTests("someone-else", List.of("USER"));
        Comment comment = existingComment("comment-1", "author-1", "post-1");
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));

        assertThatThrownBy(() -> commentService.updateComment("comment-1", new UpdateCommentRequest("hacked")))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void updateComment_missing_throwsResourceNotFound() {
        when(commentRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.updateComment("missing", new UpdateCommentRequest("x")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateComment_alreadyDeleted_throwsResourceNotFound() {
        Comment comment = existingComment("comment-1", "author-1", "post-1");
        comment.setDeleted(true);
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));

        assertThatThrownBy(() -> commentService.updateComment("comment-1", new UpdateCommentRequest("x")))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void deleteComment_byAuthor_softDeletesAndStillSaves() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Comment comment = existingComment("comment-1", "author-1", "post-1");
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));

        commentService.deleteComment("comment-1");

        ArgumentCaptor<Comment> captor = ArgumentCaptor.forClass(Comment.class);
        verify(commentRepository).save(captor.capture());
        assertThat(captor.getValue().isDeleted()).isTrue();
        assertThat(captor.getValue().getId()).isEqualTo("comment-1");
        verify(commentRepository, never()).delete(any(Comment.class));
        verify(commentRepository, never()).deleteById(any());
        // Authors keep control over their own comment even after a block or Place closure.
        Mockito.verifyNoInteractions(targetAccessService);
    }

    @Test
    void deleteComment_byNonAuthor_throwsForbiddenAndNeverSaves() {
        CurrentUserContext.setForTests("someone-else", List.of("USER"));
        Comment comment = existingComment("comment-1", "author-1", "post-1");
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));

        assertThatThrownBy(() -> commentService.deleteComment("comment-1"))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void deleteComment_missing_throwsResourceNotFound() {
        when(commentRepository.findById("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.deleteComment("missing"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void deleteComment_alreadyDeleted_throwsResourceNotFound() {
        Comment comment = existingComment("comment-1", "author-1", "post-1");
        comment.setDeleted(true);
        when(commentRepository.findById("comment-1")).thenReturn(Optional.of(comment));

        assertThatThrownBy(() -> commentService.deleteComment("comment-1"))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(commentRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void deleteComment_topLevelAndReply_emitCommentDeletedEventWithCorrectDecrementCount_236() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));
        Comment topLevel = existingComment("c-top", "author-1", "post-1");
        when(commentRepository.findById("c-top")).thenReturn(Optional.of(topLevel));

        commentService.deleteComment("c-top");

        ArgumentCaptor<CommentDeletedEvent> topCaptor = ArgumentCaptor.forClass(CommentDeletedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.COMMENT_DELETED), eq("c-top"), topCaptor.capture());
        assertThat(topCaptor.getValue().targetId()).isEqualTo("post-1");
        assertThat(topCaptor.getValue().parentCommentId()).isNull();
        assertThat(topCaptor.getValue().decrementCount()).isEqualTo(1);

        Comment reply = existingComment("c-rep", "author-1", "post-1");
        reply.setParentCommentId("c-top");
        when(commentRepository.findById("c-rep")).thenReturn(Optional.of(reply));

        commentService.deleteComment("c-rep");

        ArgumentCaptor<CommentDeletedEvent> repCaptor = ArgumentCaptor.forClass(CommentDeletedEvent.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.COMMENT_DELETED), eq("c-rep"), repCaptor.capture());
        assertThat(repCaptor.getValue().parentCommentId()).isEqualTo("c-top");
        assertThat(repCaptor.getValue().decrementCount()).isZero();
    }

    @Test
    void updateComment_blankOrNullContent_throwsBadRequest_230() {
        CurrentUserContext.setForTests("author-1", List.of("USER"));

        assertThatThrownBy(() -> commentService.updateComment("c-1", new UpdateCommentRequest("   ")))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> commentService.updateComment("c-1", new UpdateCommentRequest(null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> commentService.updateComment("c-1", null))
                .isInstanceOf(BadRequestException.class);
        verify(commentRepository, never()).save(any());
    }
}
