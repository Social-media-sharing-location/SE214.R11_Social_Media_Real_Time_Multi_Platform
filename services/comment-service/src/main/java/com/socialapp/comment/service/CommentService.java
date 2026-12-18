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
import com.socialapp.common.moderation.ProfanityFilter;
import com.socialapp.common.security.CurrentUserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class CommentService {

    private final CommentRepository commentRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final CommentTargetAccessService targetAccessService;

    // Field-injected (like PostService.typedRelationships) so the constructor stays unchanged.
    @org.springframework.beans.factory.annotation.Autowired
    private CommentBlockGuard blockGuard;

    public Comment createComment(CreateCommentRequest request) {
        if (request.targetType() == null) {
            throw new BadRequestException("targetType is required");
        }
        if (request.targetId() == null || request.targetId().isBlank()) {
            throw new BadRequestException("targetId is required");
        }
        if (request.content() == null || request.content().isBlank()) {
            throw new BadRequestException("content must not be blank");
        }
        rejectIfProfane(request.content());

        String authorId = CurrentUserContext.getUserId();
        if (authorId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        // The owner comes from post-service, never from the client: a REVIEW reader
        // does not know (and must not need) the reviewer's identity to comment.
        ContentAccessResponse target = targetAccessService.requireInteractive(
                request.targetType(), request.targetId(), authorId);

        String parentCommentId = (request.parentCommentId() == null || request.parentCommentId().isBlank())
                ? null
                : request.parentCommentId();
        String parentAuthorId = null;
        if (parentCommentId != null) {
            Comment parent = findActiveComment(parentCommentId);
            if (parent.getTargetType() != request.targetType()
                    || !parent.getTargetId().equals(request.targetId())) {
                throw new BadRequestException("Reply parent must belong to the same content target");
            }
            // SE214-64: no new replies to a comment whose author is blocked either way.
            if (blockGuard.isBlocked(parent.getAuthorId(), authorId)) {
                throw new ForbiddenException("You cannot reply to this comment because a block exists with its author");
            }
            parentAuthorId = parent.getAuthorId();
        }

        Comment comment = Comment.builder()
                .targetType(request.targetType())
                .targetId(request.targetId())
                .authorId(authorId)
                .targetOwnerId(target.ownerId())
                .parentCommentId(parentCommentId)
                .content(request.content())
                .build();

        Comment saved = commentRepository.save(comment);

        CommentCreatedEvent event = new CommentCreatedEvent(
                saved.getId(), saved.getTargetType().name(), saved.getTargetId(), saved.getAuthorId(),
                saved.getTargetOwnerId(), saved.getParentCommentId(), parentAuthorId, Instant.now());
        kafkaTemplate.send(KafkaTopics.COMMENT_CREATED, saved.getId(), event);

        return saved;
    }

    public Page<Comment> getTopLevelComments(TargetType targetType, String targetId, Pageable pageable) {
        targetAccessService.requireReadable(targetType, targetId, CurrentUserContext.getUserId());
        return commentRepository.findByTargetTypeAndTargetIdAndParentCommentIdIsNullAndDeletedFalseOrderByCreatedAtDesc(
                targetType, targetId, pageable);
    }

    public Page<Comment> getReplies(String parentCommentId, Pageable pageable) {
        Comment parent = findActiveComment(parentCommentId);
        targetAccessService.requireReadable(parent.getTargetType(), parent.getTargetId(), CurrentUserContext.getUserId());
        return commentRepository.findByParentCommentIdAndTargetTypeAndTargetIdAndDeletedFalseOrderByCreatedAtAsc(
                parentCommentId, parent.getTargetType(), parent.getTargetId(), pageable);
    }

    /** Internal viewer-aware lookup so new reactions on comments inherit parent privacy, closure, and block rules. */
    public ContentAccessResponse reactionAccess(String commentId, String viewerId) {
        return commentRepository.findByIdAndDeletedFalse(commentId)
                .map(comment -> {
                    ContentAccessResponse target = targetAccessService.check(
                            comment.getTargetType(), comment.getTargetId(), viewerId);
                    if (!target.exists()) {
                        return new ContentAccessResponse(false, false, null);
                    }
                    if (!target.accessible()) {
                        return new ContentAccessResponse(true, false, comment.getAuthorId(), target.denialCode());
                    }
                    // SE214-64: a block with the comment's author also refuses new reactions on it.
                    boolean accessible = !blockGuard.isBlocked(comment.getAuthorId(), viewerId);
                    return new ContentAccessResponse(true, accessible, comment.getAuthorId());
                })
                .orElseGet(() -> new ContentAccessResponse(false, false, null));
    }

    /** Internal viewer-aware lookup for reading reaction history on a comment; closed Places stay readable. */
    public ContentAccessResponse reactionReadAccess(String commentId, String viewerId) {
        return commentRepository.findByIdAndDeletedFalse(commentId)
                .map(comment -> {
                    ContentAccessResponse target = targetAccessService.checkRead(
                            comment.getTargetType(), comment.getTargetId(), viewerId);
                    return new ContentAccessResponse(target.exists(), target.exists() && target.accessible(), null);
                })
                .orElseGet(() -> new ContentAccessResponse(false, false, null));
    }

    private Comment findActiveComment(String id) {
        return commentRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found: " + id));
    }

    private Comment getOwnedActiveComment(String id) {
        Comment comment = commentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Comment not found: " + id));
        if (comment.isDeleted()) {
            throw new ResourceNotFoundException("Comment not found: " + id);
        }
        return comment;
    }

    public Comment updateComment(String id, UpdateCommentRequest request) {
        if (request == null || request.content() == null || request.content().isBlank()) {
            throw new BadRequestException("content must not be blank");
        }
        Comment comment = getOwnedActiveComment(id);
        String currentUserId = CurrentUserContext.getUserId();
        if (!comment.getAuthorId().equals(currentUserId)) {
            throw new ForbiddenException("Only the author can edit this comment");
        }
        targetAccessService.requireInteractive(comment.getTargetType(), comment.getTargetId(), currentUserId);
        rejectIfProfane(request.content());
        comment.setContent(request.content());
        comment.setUpdatedAt(Instant.now());
        return commentRepository.save(comment);
    }

    public void deleteComment(String id) {
        Comment comment = getOwnedActiveComment(id);
        String currentUserId = CurrentUserContext.getUserId();
        if (!comment.getAuthorId().equals(currentUserId)) {
            throw new ForbiddenException("Only the author can delete this comment");
        }
        comment.setDeleted(true);
        comment.setUpdatedAt(Instant.now());
        commentRepository.save(comment);
        publishDeleted(comment);
    }

    /** Driven by moderation-service's ContentRemovedEvent — idempotent soft-delete. */
    public void removeForModeration(String commentId) {
        commentRepository.findById(commentId).ifPresent(comment -> {
            if (comment.isDeleted()) {
                return;
            }
            comment.setDeleted(true);
            comment.setUpdatedAt(Instant.now());
            commentRepository.save(comment);
            publishDeleted(comment);
        });
    }

    private void publishDeleted(Comment comment) {
        int decrementCount = comment.getParentCommentId() == null ? 1 : 0;
        CommentDeletedEvent event = new CommentDeletedEvent(
                comment.getId(),
                comment.getTargetType().name(),
                comment.getTargetId(),
                comment.getParentCommentId(),
                decrementCount,
                Instant.now());
        kafkaTemplate.send(KafkaTopics.COMMENT_DELETED, comment.getId(), event);
    }

    private void rejectIfProfane(String content) {
        if (ProfanityFilter.containsProfanity(content)) {
            throw new BadRequestException("Content violates community guidelines");
        }
    }
}
