package com.socialapp.fanpage.service;

import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.PageEvent;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.moderation.ProfanityFilter;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.fanpage.dto.AddAdminRequest;
import com.socialapp.fanpage.dto.CreateFanpageRequest;
import com.socialapp.fanpage.dto.FanpageOwnerTransferResponse;
import com.socialapp.fanpage.dto.TransferOwnerRequest;
import com.socialapp.fanpage.dto.UpdateFanpageRequest;
import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.PageAdmin;
import com.socialapp.fanpage.entity.PageFollower;
import com.socialapp.fanpage.repository.FanpageDeclaredAmenityRepository;
import com.socialapp.fanpage.repository.FanpagePlaceVerificationRepository;
import com.socialapp.fanpage.repository.FanpagePromotionRepository;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.FanpageSelfDeclaredProfileRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import com.socialapp.fanpage.repository.PageFollowerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class FanpageService {

    private final FanpageRepository fanpageRepository;
    private final PageFollowerRepository pageFollowerRepository;
    private final PageAdminRepository pageAdminRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired(required = false)
    private FanpageSelfDeclaredProfileRepository selfDeclaredProfileRepository;

    @Autowired(required = false)
    private FanpageDeclaredAmenityRepository declaredAmenityRepository;

    @Autowired(required = false)
    private FanpagePromotionRepository promotionRepository;

    @Autowired(required = false)
    private FanpagePlaceVerificationRepository verificationRepository;

    void setVerificationRepository(FanpagePlaceVerificationRepository verificationRepository) {
        this.verificationRepository = verificationRepository;
    }

    @Transactional
    public Fanpage createPage(CreateFanpageRequest request) {
        String userId = requireUserId();
        rejectIfProfane(request.name());
        rejectIfProfane(request.description());

        Fanpage page = Fanpage.builder()
                .name(request.name())
                .category(request.category())
                .description(request.description())
                .ownerId(userId)
                .followerCount(0)
                .build();
        page = fanpageRepository.save(page);

        PageAdmin owner = PageAdmin.builder()
                .pageId(page.getId())
                .userId(userId)
                .role(AdminRole.OWNER)
                .addedAt(Instant.now())
                .build();
        pageAdminRepository.save(owner);

        publish(page.getId(), userId, "CREATED");
        return page;
    }

    public Fanpage getPage(String id) {
        return fanpageRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Fanpage not found: " + id));
    }

    /** C-13: OWNER or ADMIN may update basic Fanpage metadata (name, description, category, avatar, cover). */
    @Transactional
    public Fanpage updatePage(String pageId, UpdateFanpageRequest request) {
        String currentUserId = requireUserId();
        Fanpage page = getPage(pageId);
        requireAdminOrOwner(pageId, currentUserId);
        if (request == null) {
            throw new BadRequestException("Update payload is required");
        }
        if (request.name() != null) {
            String trimmedName = request.name().trim();
            if (trimmedName.isEmpty()) {
                throw new BadRequestException("Fanpage name must not be blank");
            }
            rejectIfProfane(trimmedName);
            page.setName(trimmedName);
        }
        if (request.description() != null) {
            String trimmedDesc = request.description().trim();
            if (!trimmedDesc.isEmpty()) {
                rejectIfProfane(trimmedDesc);
                page.setDescription(trimmedDesc);
            } else {
                page.setDescription(null);
            }
        }
        if (request.category() != null) {
            String trimmedCat = request.category().trim();
            if (!trimmedCat.isEmpty()) {
                rejectIfProfane(trimmedCat);
                page.setCategory(trimmedCat);
            } else {
                page.setCategory(null);
            }
        }
        if (request.avatarUrl() != null) {
            page.setAvatarUrl(normalizeSafeMediaUrl(request.avatarUrl(), "avatarUrl"));
        }
        if (request.coverUrl() != null) {
            page.setCoverUrl(normalizeSafeMediaUrl(request.coverUrl(), "coverUrl"));
        }
        Fanpage saved = fanpageRepository.save(page);
        publish(pageId, currentUserId, "UPDATED");
        return saved;
    }

    /** C-13: OWNER-only Fanpage deletion; cleans up verifications and dependent records so any Place is freed. */
    @Transactional
    public void deletePage(String pageId) {
        String currentUserId = requireUserId();
        Fanpage page = getPage(pageId);
        requireOwner(pageId, currentUserId);
        deletePageRecords(page);
        publish(pageId, currentUserId, "DELETED");
    }

    /** Internal authorization query used by post-service before accepting a page post. */
    public boolean canCreatePost(String pageId, String authorId) {
        if (!fanpageRepository.existsById(pageId) || authorId == null || authorId.isBlank()) {
            return false;
        }
        return pageAdminRepository.findByPageIdAndUserId(pageId, authorId)
                .map(admin -> admin.getRole() == AdminRole.OWNER
                        || admin.getRole() == AdminRole.ADMIN
                        || admin.getRole() == AdminRole.EDITOR)
                .orElse(false);
    }

    public Page<Fanpage> listPages(String name, Pageable pageable) {
        if (name != null && !name.isBlank()) {
            return fanpageRepository.findByNameContainingIgnoreCase(name, pageable);
        }
        return fanpageRepository.findAll(pageable);
    }

    @Transactional
    public PageFollower follow(String pageId) {
        String userId = requireUserId();
        Fanpage page = getPage(pageId);

        if (pageFollowerRepository.existsByPageIdAndUserId(pageId, userId)) {
            throw new ConflictException("Already following this page");
        }

        PageFollower follower = PageFollower.builder()
                .pageId(pageId)
                .userId(userId)
                .createdAt(Instant.now())
                .build();
        pageFollowerRepository.save(follower);

        page.setFollowerCount(page.getFollowerCount() + 1);
        fanpageRepository.save(page);

        publish(pageId, userId, "FOLLOWED");
        return follower;
    }

    @Transactional
    public void unfollow(String pageId) {
        String userId = requireUserId();
        PageFollower follower = pageFollowerRepository.findByPageIdAndUserId(pageId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Not following this page"));
        pageFollowerRepository.delete(follower);

        Fanpage page = getPage(pageId);
        page.setFollowerCount(Math.max(0, page.getFollowerCount() - 1));
        fanpageRepository.save(page);
    }

    @Transactional
    public PageAdmin addOrUpdateAdmin(String pageId, AddAdminRequest request) {
        String currentUserId = requireUserId();
        requireOwner(pageId, currentUserId);
        Fanpage page = getPage(pageId);

        // SE214-42 / F03 (AT-31, BR-16): Regular admin management can NEVER assign or modify OWNER.
        if (request.role() == AdminRole.OWNER) {
            throw new ForbiddenException(
                    "OWNER_ESCALATION_FORBIDDEN",
                    "Cannot assign OWNER role via regular admin management; ownership transfer is restricted");
        }

        Optional<PageAdmin> existing = pageAdminRepository.findByPageIdAndUserId(pageId, request.userId());
        if ((existing.isPresent() && existing.get().getRole() == AdminRole.OWNER)
                || Objects.equals(page.getOwnerId(), request.userId())) {
            throw new ForbiddenException(
                    "OWNER_MODIFICATION_FORBIDDEN",
                    "Cannot modify page owner role via regular admin management; ownership transfer is restricted");
        }

        PageAdmin admin = existing
                .orElseGet(() -> PageAdmin.builder()
                        .pageId(pageId)
                        .userId(request.userId())
                        .addedAt(Instant.now())
                        .build());
        admin.setRole(request.role());
        return pageAdminRepository.save(admin);
    }

    @Transactional
    public void removeAdmin(String pageId, String userId) {
        String currentUserId = requireUserId();
        boolean selfLeave = currentUserId.equals(userId);
        if (!selfLeave) {
            requireOwner(pageId, currentUserId);
        }

        PageAdmin admin = pageAdminRepository.findByPageIdAndUserId(pageId, userId)
                .orElseThrow(() -> selfLeave
                        ? new ForbiddenException("PERMISSION_DENIED", "Only page owner may perform this action")
                        : new ResourceNotFoundException("User is not an admin of this page"));

        if (admin.getRole() == AdminRole.OWNER) {
            throw new BadRequestException("Cannot remove page owner; ownership transfer is restricted");
        }

        pageAdminRepository.delete(admin);
    }

    @Transactional(readOnly = true)
    public List<PageAdmin> listAdmins(String pageId) {
        String currentUserId = requireUserId();
        getPage(pageId);
        if (!isPlatformAdmin()) {
            pageAdminRepository.findByPageIdAndUserId(pageId, currentUserId)
                    .orElseThrow(() -> new ForbiddenException(
                            "PERMISSION_DENIED",
                            "Only page managers or platform admins may view the admin list"));
        }
        return pageAdminRepository.findByPageIdOrderByAddedAtAsc(pageId);
    }

    /**
     * Platform-Admin-only OWNER transfer flow (SE214-42, SRS §8.2 & §10.1 F03).
     * Atomically updates {@code fanpages.owner_id} and {@code page_admins} roles.
     */
    @Transactional
    public FanpageOwnerTransferResponse transferOwnership(String pageId, TransferOwnerRequest request) {
        String platformAdminId = requirePlatformAdmin();
        if (request == null || request.newOwnerUserId() == null || request.newOwnerUserId().isBlank()) {
            throw new BadRequestException("newOwnerUserId is required");
        }
        String newOwnerId = request.newOwnerUserId().trim();
        AdminRole previousOwnerNewRole = request.demotePreviousOwnerTo() == null
                ? AdminRole.ADMIN
                : request.demotePreviousOwnerTo();
        if (previousOwnerNewRole == AdminRole.OWNER) {
            throw new BadRequestException("demotePreviousOwnerTo cannot be OWNER");
        }

        Fanpage page = getPage(pageId);
        String previousOwnerId = page.getOwnerId();
        if (newOwnerId.equals(previousOwnerId)) {
            throw new BadRequestException("User is already the OWNER of this fanpage");
        }

        Instant now = Instant.now();
        List<PageAdmin> currentOwners = pageAdminRepository.findByPageIdAndRole(pageId, AdminRole.OWNER);
        for (PageAdmin ownerRow : currentOwners) {
            if (!ownerRow.getUserId().equals(newOwnerId)) {
                ownerRow.setRole(previousOwnerNewRole);
                pageAdminRepository.save(ownerRow);
            }
        }

        PageAdmin newOwnerRow = pageAdminRepository.findByPageIdAndUserId(pageId, newOwnerId)
                .orElseGet(() -> PageAdmin.builder()
                        .pageId(pageId)
                        .userId(newOwnerId)
                        .addedAt(now)
                        .build());
        newOwnerRow.setRole(AdminRole.OWNER);
        pageAdminRepository.save(newOwnerRow);

        page.setOwnerId(newOwnerId);
        fanpageRepository.save(page);

        publish(pageId, platformAdminId, "OWNER_TRANSFERRED");
        String normalizedReason = request.reason() == null || request.reason().isBlank() ? null : request.reason().trim();
        return new FanpageOwnerTransferResponse(
                pageId,
                previousOwnerId,
                newOwnerId,
                previousOwnerNewRole,
                platformAdminId,
                normalizedReason,
                now
        );
    }

    public String requirePlatformAdmin() {
        String userId = requireUserId();
        if (!isPlatformAdmin()) {
            throw new ForbiddenException(
                    "PERMISSION_DENIED",
                    "Only platform admins may transfer Fanpage ownership");
        }
        return userId;
    }

    private boolean isPlatformAdmin() {
        List<String> roles = CurrentUserContext.getRoles();
        if (roles == null || roles.isEmpty()) {
            return false;
        }
        return roles.stream().anyMatch(role -> "ADMIN".equalsIgnoreCase(role) || "ROLE_ADMIN".equalsIgnoreCase(role));
    }

    public Page<PageFollower> listFollowers(String pageId, Pageable pageable) {
        return pageFollowerRepository.findByPageId(pageId, pageable);
    }

    public Page<Fanpage> myManagedPages(Pageable pageable) {
        String userId = requireUserId();
        Page<PageAdmin> adminRows = pageAdminRepository.findByUserId(userId, pageable);

        List<String> pageIds = adminRows.getContent().stream()
                .map(PageAdmin::getPageId)
                .toList();
        Map<String, Fanpage> pagesById = fanpageRepository.findAllById(pageIds).stream()
                .collect(Collectors.toMap(Fanpage::getId, p -> p));
        List<Fanpage> pages = pageIds.stream()
                .map(pagesById::get)
                .filter(Objects::nonNull)
                .toList();

        return new PageImpl<>(pages, pageable, adminRows.getTotalElements());
    }

    public Page<Fanpage> myFollowedPages(Pageable pageable) {
        String userId = requireUserId();
        Page<PageFollower> followerRows = pageFollowerRepository.findByUserId(userId, pageable);

        List<String> pageIds = followerRows.getContent().stream()
                .map(PageFollower::getPageId)
                .toList();
        Map<String, Fanpage> pagesById = fanpageRepository.findAllById(pageIds).stream()
                .collect(Collectors.toMap(Fanpage::getId, p -> p));
        List<Fanpage> pages = pageIds.stream()
                .map(pagesById::get)
                .filter(Objects::nonNull)
                .toList();

        return new PageImpl<>(pages, pageable, followerRows.getTotalElements());
    }

    private void requireOwner(String pageId, String userId) {
        PageAdmin admin = pageAdminRepository.findByPageIdAndUserId(pageId, userId)
                .orElseThrow(() -> new ForbiddenException("Only page owner may perform this action"));
        if (admin.getRole() != AdminRole.OWNER) {
            throw new ForbiddenException("Only page owner may perform this action");
        }
    }

    private void requireAdminOrOwner(String pageId, String userId) {
        PageAdmin admin = pageAdminRepository.findByPageIdAndUserId(pageId, userId)
                .orElseThrow(() -> new ForbiddenException("Only page admins or the owner may perform this action"));
        if (admin.getRole() != AdminRole.OWNER && admin.getRole() != AdminRole.ADMIN) {
            throw new ForbiddenException("Only page admins or the owner may perform this action");
        }
    }

    private void publish(String pageId, String actorId, String type) {
        kafkaTemplate.send(KafkaTopics.PAGE, new PageEvent(pageId, actorId, type, Instant.now()));
    }

    private String requireUserId() {
        String userId = CurrentUserContext.getUserId();
        if (userId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        return userId;
    }

    /** Driven by moderation-service's ContentRemovedEvent — idempotent, a no-op if already gone. */
    @Transactional
    public void removeForModeration(String pageId) {
        fanpageRepository.findById(pageId).ifPresent(this::deletePageRecords);
    }

    private void deletePageRecords(Fanpage page) {
        String pageId = page.getId();
        if (verificationRepository != null) {
            verificationRepository.deleteByFanpageId(pageId);
        }
        if (declaredAmenityRepository != null) {
            declaredAmenityRepository.deleteByFanpageId(pageId);
        }
        if (promotionRepository != null) {
            promotionRepository.deleteByFanpageId(pageId);
        }
        if (selfDeclaredProfileRepository != null) {
            selfDeclaredProfileRepository.deleteByFanpageId(pageId);
        }
        pageFollowerRepository.deleteByPageId(pageId);
        pageAdminRepository.deleteByPageId(pageId);
        fanpageRepository.delete(page);
    }

    private String normalizeSafeMediaUrl(String raw, String field) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        if (!trimmed.startsWith("/api/media/") && !lower.startsWith("https://") && !lower.startsWith("http://")) {
            throw new BadRequestException(field + " must be a valid http(s) or /api/media/ URL");
        }
        return trimmed;
    }

    private void rejectIfProfane(String content) {
        if (ProfanityFilter.containsProfanity(content)) {
            throw new BadRequestException("Content violates community guidelines");
        }
    }
}
