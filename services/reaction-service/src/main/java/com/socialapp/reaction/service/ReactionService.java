package com.socialapp.reaction.service;

import com.socialapp.common.enums.ReactionType;
import com.socialapp.common.enums.TargetType;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.ReactionEvent;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.reaction.dto.ReactionSummaryResponse;
import com.socialapp.reaction.dto.UpsertReactionRequest;
import com.socialapp.reaction.entity.Reaction;
import com.socialapp.reaction.repository.ReactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ReactionService {

    private final ReactionRepository reactionRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final ReactionTargetAccessService targetAccessService;

    public Reaction upsert(UpsertReactionRequest request) {
        if (request.targetType() == null || request.targetId() == null || request.type() == null) {
            throw new BadRequestException("targetType, targetId and type are required");
        }
        String userId = CurrentUserContext.getUserId();
        requireAuthenticated(userId);
        String targetOwnerId = targetAccessService
                .requireInteractive(request.targetType(), request.targetId(), userId)
                .ownerId();
        if (targetOwnerId == null || targetOwnerId.isBlank()) {
            throw new IllegalStateException("Readable reaction target did not provide its owner");
        }

        Optional<Reaction> existing = reactionRepository
                .findByTargetTypeAndTargetIdAndUserId(request.targetType(), request.targetId(), userId);
        if (existing.isPresent()) {
            return changeType(existing.get(), request.type(), targetOwnerId);
        }

        Reaction created = Reaction.builder()
                .targetType(request.targetType())
                .targetId(request.targetId())
                .targetOwnerId(targetOwnerId)
                .userId(userId)
                .type(request.type())
                .build();
        Reaction saved;
        try {
            saved = reactionRepository.saveAndFlush(created);
        } catch (DataIntegrityViolationException concurrentInsert) {
            // A parallel request from the same user inserted first (unique target/user).
            // Treat this one as a type change so the total is counted only once.
            Reaction winner = reactionRepository
                    .findByTargetTypeAndTargetIdAndUserId(request.targetType(), request.targetId(), userId)
                    .orElseThrow(() -> concurrentInsert);
            return changeType(winner, request.type(), targetOwnerId);
        }

        // Only a new reaction changes the total, so only it is announced (+1 downstream).
        publishEvent(KafkaTopics.REACTION, saved, false);
        return saved;
    }

    /**
     * Changing the type (or re-sending the same one) keeps the user's single reaction, so nothing is
     * published on REACTION: its consumers treat every non-removed event as +1.
     */
    private Reaction changeType(Reaction reaction, ReactionType type, String targetOwnerId) {
        if (reaction.getType() == type && targetOwnerId.equals(reaction.getTargetOwnerId())) {
            return reaction;
        }
        boolean typeChanged = reaction.getType() != type;
        reaction.setType(type);
        reaction.setTargetOwnerId(targetOwnerId);
        Reaction saved = reactionRepository.save(reaction);
        if (typeChanged) {
            publishEvent(KafkaTopics.REACTION_CHANGED, saved, false);
        }
        return saved;
    }

    public void delete(TargetType targetType, String targetId) {
        String userId = CurrentUserContext.getUserId();
        requireAuthenticated(userId);
        Optional<Reaction> existing = reactionRepository.findByTargetTypeAndTargetIdAndUserId(targetType, targetId, userId);
        if (existing.isEmpty()) {
            return;
        }
        Reaction reaction = existing.get();
        // Two concurrent removals both find the row; only the one that deletes it reports -1.
        if (reactionRepository.deleteOne(reaction.getId()) == 1) {
            publishEvent(KafkaTopics.REACTION, reaction, true);
        }
    }

    public Optional<Reaction> getMyReaction(TargetType targetType, String targetId) {
        String userId = CurrentUserContext.getUserId();
        requireAuthenticated(userId);
        targetAccessService.requireReadable(targetType, targetId, userId);
        return reactionRepository.findByTargetTypeAndTargetIdAndUserId(targetType, targetId, userId);
    }

    public ReactionSummaryResponse getSummary(TargetType targetType, String targetId) {
        targetAccessService.requireReadable(targetType, targetId, CurrentUserContext.getUserId());
        Map<ReactionType, Long> counts = new EnumMap<>(ReactionType.class);
        long total = 0;
        for (ReactionRepository.TypeCount tc : reactionRepository.countByTarget(targetType, targetId)) {
            counts.put(tc.getType(), tc.getCount());
            total += tc.getCount();
        }
        return new ReactionSummaryResponse(counts, total);
    }

    private void requireAuthenticated(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new UnauthorizedException("Authentication required");
        }
    }

    private void publishEvent(String topic, Reaction reaction, boolean removed) {
        ReactionEvent event = new ReactionEvent(
                reaction.getId(),
                reaction.getTargetType().name(),
                reaction.getTargetId(),
                reaction.getTargetOwnerId(),
                reaction.getUserId(),
                reaction.getType().name(),
                removed,
                Instant.now());
        kafkaTemplate.send(topic, reaction.getTargetId(), event);
    }
}
