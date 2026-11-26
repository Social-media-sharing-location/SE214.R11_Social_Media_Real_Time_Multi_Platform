package com.socialapp.reaction.service;

import com.socialapp.common.enums.TargetType;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.reaction.dto.SaveItemRequest;
import com.socialapp.reaction.entity.SavedItem;
import com.socialapp.reaction.repository.SavedItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class SavedItemService {

    private final SavedItemRepository savedItemRepository;
    private final ReactionTargetAccessService targetAccessService;

    public SavedItem save(SaveItemRequest request) {
        if (request == null) {
            throw new BadRequestException("targetType and targetId are required");
        }
        requireTarget(request.targetType(), request.targetId());
        String userId = CurrentUserContext.getUserId();
        requireAuthenticated(userId);
        String targetOwnerId = targetAccessService
                .requireInteractive(request.targetType(), request.targetId(), userId)
                .ownerId();
        if (targetOwnerId == null || targetOwnerId.isBlank()) {
            throw new IllegalStateException("Readable saved target did not provide its owner");
        }

        Optional<SavedItem> existing = savedItemRepository.findByTargetTypeAndTargetIdAndUserId(
                request.targetType(), request.targetId(), userId);
        if (existing.isPresent()) {
            SavedItem saved = existing.get();
            if (!targetOwnerId.equals(saved.getTargetOwnerId())) {
                saved.setTargetOwnerId(targetOwnerId);
                return savedItemRepository.save(saved);
            }
            return saved;
        }

        try {
            return savedItemRepository.save(SavedItem.builder()
                    .targetType(request.targetType())
                    .targetId(request.targetId())
                    .targetOwnerId(targetOwnerId)
                    .userId(userId)
                    .build());
        } catch (DataIntegrityViolationException e) {
            // Two concurrent taps on the same item raced past the findBy check
            // above — the unique constraint caught it, so the row is already there.
            return savedItemRepository
                    .findByTargetTypeAndTargetIdAndUserId(request.targetType(), request.targetId(), userId)
                    .orElseThrow(() -> e);
        }
    }

    @Transactional
    public void unsave(TargetType targetType, String targetId) {
        requireTarget(targetType, targetId);
        String userId = CurrentUserContext.getUserId();
        requireAuthenticated(userId);
        savedItemRepository.deleteByTargetTypeAndTargetIdAndUserId(targetType, targetId, userId);
    }

    public Optional<SavedItem> getMine(TargetType targetType, String targetId) {
        requireTarget(targetType, targetId);
        String userId = CurrentUserContext.getUserId();
        requireAuthenticated(userId);
        if (!targetAccessService.isVisibleForSaved(targetType, targetId, userId)) {
            throw new ResourceNotFoundException("Reaction target not found");
        }
        return savedItemRepository.findByTargetTypeAndTargetIdAndUserId(targetType, targetId, userId);
    }

    public Page<SavedItem> listMine(Pageable pageable) {
        String userId = CurrentUserContext.getUserId();
        requireAuthenticated(userId);

        int pageSize = Math.max(1, pageable.getPageSize());
        long offset = Math.max(0L, pageable.getOffset());
        long targetNeeded = offset + pageSize + 1;
        long maxRawScan = Math.min(1000L, Math.max(200L, targetNeeded * 4));

        // shortcut: per-item check RPC; upgrade to batch access endpoint if saved lists exceed 200 items
        List<SavedItem> visible = new ArrayList<>();
        long scannedRaw = 0L;
        int chunk = 0;
        while (scannedRaw < maxRawScan && visible.size() < targetNeeded) {
            Pageable chunkRequest = (chunk == 0 && pageable.getPageNumber() == 0)
                    ? pageable
                    : PageRequest.of(chunk, pageSize, pageable.getSort());
            Page<SavedItem> rawPage = savedItemRepository.findByUserIdOrderByCreatedAtDesc(userId, chunkRequest);
            if (rawPage == null || rawPage.isEmpty()) {
                break;
            }
            for (SavedItem item : rawPage.getContent()) {
                scannedRaw++;
                if (targetAccessService.isVisibleForSaved(item.getTargetType(), item.getTargetId(), userId)) {
                    visible.add(item);
                    if (visible.size() >= targetNeeded) {
                        break;
                    }
                }
                if (scannedRaw >= maxRawScan) {
                    break;
                }
            }
            if (!rawPage.hasNext()) {
                break;
            }
            chunk++;
        }

        int fromIndex = (int) Math.min(offset, visible.size());
        int toIndex = (int) Math.min(offset + pageSize, visible.size());
        List<SavedItem> slice = visible.subList(fromIndex, toIndex);
        return new PageImpl<>(slice, pageable, visible.size());
    }

    private void requireTarget(TargetType targetType, String targetId) {
        if (targetType == null || targetId == null || targetId.isBlank()) {
            throw new BadRequestException("targetType and targetId are required");
        }
    }

    private void requireAuthenticated(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new UnauthorizedException("Authentication required");
        }
    }
}
