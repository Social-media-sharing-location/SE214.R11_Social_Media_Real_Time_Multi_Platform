package com.socialapp.comment.service;

import com.socialapp.comment.client.UserRelationshipClient;
import com.socialapp.comment.dto.CreateCommentRequest;
import com.socialapp.comment.entity.Comment;
import com.socialapp.comment.repository.CommentRepository;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.security.CurrentUserContext;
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
 * SE214-64: a block between the acting user and a comment's author (either
 * direction, resolved by user-service) refuses replies to that comment and
 * reactions on it. Existing comments are never deleted. Blocks with the post
 * author are enforced by post-service's comment-access check.
 */
@ExtendWith(MockitoExtension.class)
class CommentBlockEnforcementTest {

    @Mock
    private CommentRepository commentRepository;
    @Mock
    private CommentTargetAccessService targetAccessService;
    @Mock
    private UserRelationshipClient relationships;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private CommentService commentService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        commentService = new CommentService(commentRepository, kafkaTemplate, targetAccessService);
        ReflectionTestUtils.setField(commentService, "blockGuard", new CommentBlockGuard(relationships));
    }

    @AfterEach
    void clearUser() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void reply_toCommentOfBlockedAuthor_isForbiddenWithoutSaveOrEvent() {
        CurrentUserContext.setForTests("blocked-user", List.of("USER"));
        when(targetAccessService.requireInteractive(TargetType.POST, "post-1", "blocked-user"))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner"));
        when(commentRepository.findByIdAndDeletedFalse("parent-1"))
                .thenReturn(Optional.of(comment("parent-1", "comment-author")));
        when(relationships.get("comment-author", "blocked-user"))
                .thenReturn(new UserRelationshipClient.Relationship(true, false));

        assertThatThrownBy(() -> commentService.createComment(new CreateCommentRequest(
                TargetType.POST, "post-1", "post-owner", "reply after block", "parent-1")))
                .isInstanceOf(ForbiddenException.class);

        verify(commentRepository, never()).save(any());
        verify(commentRepository, never()).delete(any());
        verify(kafkaTemplate, never()).send(any(), any(), any());
    }

    @Test
    void reply_toCommentOfUnblockedAuthor_isSaved() {
        CurrentUserContext.setForTests("viewer", List.of("USER"));
        when(targetAccessService.requireInteractive(TargetType.POST, "post-1", "viewer"))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner"));
        when(commentRepository.findByIdAndDeletedFalse("parent-1"))
                .thenReturn(Optional.of(comment("parent-1", "comment-author")));
        when(relationships.get("comment-author", "viewer"))
                .thenReturn(new UserRelationshipClient.Relationship(false, false));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        Comment saved = commentService.createComment(new CreateCommentRequest(
                TargetType.POST, "post-1", "post-owner", "hello", "parent-1"));

        assertThat(saved.getParentCommentId()).isEqualTo("parent-1");
    }

    @Test
    void reply_whenUserServiceIsDown_failsClosedWith503() {
        CurrentUserContext.setForTests("viewer", List.of("USER"));
        when(targetAccessService.requireInteractive(TargetType.POST, "post-1", "viewer"))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner"));
        when(commentRepository.findByIdAndDeletedFalse("parent-1"))
                .thenReturn(Optional.of(comment("parent-1", "comment-author")));
        when(relationships.get("comment-author", "viewer")).thenThrow(new RuntimeException("connection refused"));

        assertThatThrownBy(() -> commentService.createComment(new CreateCommentRequest(
                TargetType.POST, "post-1", "post-owner", "hello", "parent-1")))
                .isInstanceOf(ServiceUnavailableException.class);

        verify(commentRepository, never()).save(any());
    }

    @Test
    void reactionAccess_onCommentOfBlockedAuthor_isDeniedButCommentStillExists() {
        when(commentRepository.findByIdAndDeletedFalse("c-1")).thenReturn(Optional.of(comment("c-1", "comment-author")));
        when(targetAccessService.check(TargetType.POST, "post-1", "blocked-user"))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner"));
        when(relationships.get("comment-author", "blocked-user"))
                .thenReturn(new UserRelationshipClient.Relationship(true, false));

        ContentAccessResponse access = commentService.reactionAccess("c-1", "blocked-user");

        assertThat(access.exists()).isTrue();
        assertThat(access.accessible()).isFalse();
        assertThat(access.ownerId()).isEqualTo("comment-author");
    }

    @Test
    void reactionAccess_onCommentOfUnblockedAuthor_isAllowed() {
        when(commentRepository.findByIdAndDeletedFalse("c-1")).thenReturn(Optional.of(comment("c-1", "comment-author")));
        when(targetAccessService.check(TargetType.POST, "post-1", "viewer"))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner"));
        when(relationships.get("comment-author", "viewer"))
                .thenReturn(new UserRelationshipClient.Relationship(false, true));

        assertThat(commentService.reactionAccess("c-1", "viewer").accessible()).isTrue();
    }

    @Test
    void reactionAccess_onOwnComment_needsNoRelationshipLookup() {
        when(commentRepository.findByIdAndDeletedFalse("c-1")).thenReturn(Optional.of(comment("c-1", "me")));
        when(targetAccessService.check(TargetType.POST, "post-1", "me"))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner"));

        assertThat(commentService.reactionAccess("c-1", "me").accessible()).isTrue();
        verifyNoInteractions(relationships);
    }

    private Comment comment(String id, String authorId) {
        return Comment.builder()
                .id(id)
                .targetType(TargetType.POST)
                .targetId("post-1")
                .authorId(authorId)
                .targetOwnerId("post-owner")
                .content("existing comment")
                .build();
    }
}
