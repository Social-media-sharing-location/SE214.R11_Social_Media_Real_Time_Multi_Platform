package com.socialapp.user.service;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.user.dto.UpdateProfileRequest;
import com.socialapp.user.dto.UserProfileResponse;
import com.socialapp.user.entity.Block;
import com.socialapp.user.entity.UserProfile;
import com.socialapp.user.repository.BlockRepository;
import com.socialapp.user.repository.UserProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserProfileService {

    public static final String DEFAULT_PROVISIONED_NAME = "Thành viên";
    private static final int MAX_PAGE_SIZE = 100;

    private final UserProfileRepository userProfileRepository;
    private final BlockRepository blockRepository;

    public UserProfileResponse getProfile(String id) {
        String viewerId = CurrentUserContext.getUserId();
        if (viewerId != null && !viewerId.isBlank() && !viewerId.equals(id)
                && blockRepository.existsEitherDirection(viewerId, id)) {
            throw new ResourceNotFoundException("User profile not found: " + id);
        }
        return UserProfileResponse.from(findOrThrow(id));
    }

    public UserProfileResponse getMe(String currentUserId) {
        return getMe(currentUserId, null);
    }

    /**
     * C-03: Auth registration returns JWT immediately while {@code USER_REGISTERED} arrives
     * asynchronously over Kafka. If the authenticated caller's profile row does not exist yet,
     * lazily provision a minimal default profile row (idempotent under concurrent Kafka arrival).
     */
    public UserProfileResponse getMe(String currentUserId, String fallbackEmail) {
        requireAuth(currentUserId);
        return userProfileRepository.findById(currentUserId)
                .map(UserProfileResponse::from)
                .orElseGet(() -> provisionMinimalProfile(currentUserId, fallbackEmail));
    }

    private UserProfileResponse provisionMinimalProfile(String userId, String fallbackEmail) {
        Instant now = Instant.now();
        UserProfile draft = UserProfile.builder()
                .id(userId)
                .fullName(deriveFallbackName(fallbackEmail))
                .readReceiptsEnabled(true)
                .createdAt(now)
                .updatedAt(now)
                .build();
        try {
            return UserProfileResponse.from(userProfileRepository.saveAndFlush(draft));
        } catch (DataIntegrityViolationException concurrentInsert) {
            return UserProfileResponse.from(findOrThrow(userId));
        }
    }

    public static String deriveFallbackName(String fallbackEmail) {
        if (fallbackEmail == null || fallbackEmail.isBlank()) {
            return DEFAULT_PROVISIONED_NAME;
        }
        String trimmed = fallbackEmail.trim();
        int at = trimmed.indexOf('@');
        String candidate = at > 0 ? trimmed.substring(0, at).trim() : trimmed;
        return candidate.isEmpty() ? DEFAULT_PROVISIONED_NAME : candidate;
    }

    @Transactional
    public UserProfileResponse updateMe(String currentUserId, UpdateProfileRequest request) {
        requireAuth(currentUserId);
        UserProfile profile = findOrThrow(currentUserId);
        if (request.fullName() != null) {
            profile.setFullName(request.fullName());
        }
        if (request.bio() != null) {
            profile.setBio(request.bio());
        }
        if (request.dob() != null) {
            profile.setDob(request.dob());
        }
        if (request.gender() != null) {
            profile.setGender(request.gender());
        }
        if (request.location() != null) {
            profile.setLocation(request.location());
        }
        if (request.workplace() != null) {
            profile.setWorkplace(request.workplace());
        }
        if (request.readReceiptsEnabled() != null) {
            profile.setReadReceiptsEnabled(request.readReceiptsEnabled());
        }
        profile.setUpdatedAt(Instant.now());
        return UserProfileResponse.from(userProfileRepository.save(profile));
    }

    @Transactional
    public UserProfileResponse updateAvatar(String currentUserId, String mediaUrl) {
        requireAuth(currentUserId);
        UserProfile profile = findOrThrow(currentUserId);
        profile.setAvatarUrl(mediaUrl);
        profile.setUpdatedAt(Instant.now());
        return UserProfileResponse.from(userProfileRepository.save(profile));
    }

    @Transactional
    public UserProfileResponse updateCover(String currentUserId, String mediaUrl) {
        requireAuth(currentUserId);
        UserProfile profile = findOrThrow(currentUserId);
        profile.setCoverUrl(mediaUrl);
        profile.setUpdatedAt(Instant.now());
        return UserProfileResponse.from(userProfileRepository.save(profile));
    }

    public Page<UserProfileResponse> search(String query, Pageable pageable) {
        if (query == null || query.isBlank()) {
            throw new BadRequestException("Search query must not be blank");
        }
        Pageable safePageable = boundPageable(pageable);
        String viewerId = CurrentUserContext.getUserId();
        if (viewerId != null && !viewerId.isBlank()) {
            Set<String> blockedIds = blockRepository.findByBlockerIdOrBlockedId(viewerId, viewerId).stream()
                    .map(block -> viewerId.equals(block.getBlockerId()) ? block.getBlockedId() : block.getBlockerId())
                    .collect(Collectors.toSet());
            if (!blockedIds.isEmpty()) {
                return userProfileRepository
                        .findByFullNameContainingIgnoreCaseAndIdNotIn(query, blockedIds, safePageable)
                        .map(UserProfileResponse::from);
            }
        }
        return userProfileRepository.findByFullNameContainingIgnoreCase(query, safePageable)
                .map(UserProfileResponse::from);
    }

    private static Pageable boundPageable(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, 20);
        }
        if (pageable.getPageSize() >= 1 && pageable.getPageSize() <= MAX_PAGE_SIZE && pageable.getPageNumber() >= 0) {
            return pageable;
        }
        return PageRequest.of(
                Math.max(0, pageable.getPageNumber()),
                Math.min(MAX_PAGE_SIZE, Math.max(1, pageable.getPageSize())),
                pageable.getSort());
    }

    private UserProfile findOrThrow(String id) {
        return userProfileRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User profile not found: " + id));
    }

    private void requireAuth(String currentUserId) {
        if (currentUserId == null || currentUserId.isBlank()) {
            throw new UnauthorizedException("Not authenticated");
        }
    }
}
