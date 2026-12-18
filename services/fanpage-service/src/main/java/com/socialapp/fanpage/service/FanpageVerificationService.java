package com.socialapp.fanpage.service;

import com.socialapp.common.event.FanpagePlaceVerifiedEvent;
import com.socialapp.common.event.KafkaTopics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.fanpage.client.FanpageMediaClient;
import com.socialapp.fanpage.client.PlaceClient;
import com.socialapp.fanpage.dto.EvidenceItem;
import com.socialapp.fanpage.dto.FanpagePlaceMergeResult;
import com.socialapp.fanpage.dto.EvidenceType;
import com.socialapp.fanpage.dto.SubmitVerificationRequest;
import com.socialapp.fanpage.dto.VerificationDecisionRequest;
import com.socialapp.fanpage.dto.VerificationResponse;
import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.FanpagePlaceVerification;
import com.socialapp.fanpage.entity.PageAdmin;
import com.socialapp.fanpage.entity.VerificationStatus;
import com.socialapp.fanpage.repository.FanpagePlaceVerificationRepository;
import com.socialapp.fanpage.repository.FanpageSelfDeclaredProfileRepository;
import com.socialapp.fanpage.repository.FanpageDeclaredAmenityRepository;
import com.socialapp.fanpage.repository.FanpagePromotionRepository;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import feign.FeignException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

@Service
@RequiredArgsConstructor
@Slf4j
public class FanpageVerificationService {

    private static final Set<String> IMAGE_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp"
    );

    private final FanpageRepository fanpageRepository;
    private final PageAdminRepository pageAdminRepository;
    private final FanpagePlaceVerificationRepository verificationRepository;
    private final FanpageSelfDeclaredProfileRepository profileRepository;
    private final FanpageDeclaredAmenityRepository declaredAmenityRepository;
    private final FanpagePromotionRepository promotionRepository;
    private final PlaceClient placeClient;
    private final FanpageMediaClient mediaClient;
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    @Transactional
    public VerificationResponse submitVerification(SubmitVerificationRequest request) {
        String userId = requireUserId();

        // 1. Check fanpage exists
        Fanpage page = fanpageRepository.findById(request.fanpageId())
                .orElseThrow(() -> new ResourceNotFoundException("Fanpage not found: " + request.fanpageId()));

        // 2. Caller must be OWNER of the Fanpage
        PageAdmin admin = pageAdminRepository.findByPageIdAndUserId(page.getId(), userId)
                .orElseThrow(() -> new ForbiddenException("Only page owner may apply for place verification"));
        if (admin.getRole() != AdminRole.OWNER) {
            throw new ForbiddenException("Only page owner may apply for place verification");
        }

        // 3. Verify Place exists and is open for verification
        PlaceClient.PlaceDto place = requireVerifiablePlace(request.placeId());

        // 4. Evidence check per BR-15 based on Place's category
        String placeCategory = place.primaryCategoryId();
        String effectiveCategory = (placeCategory != null && !placeCategory.isBlank()) ? placeCategory : request.businessCategory();
        boolean requiresFood = isFood(placeCategory) || isFood(request.businessCategory());
        boolean requiresFashion = isFashion(placeCategory) || isFashion(request.businessCategory());

        List<String> mediaIds;
        if (request.evidence() != null && !request.evidence().isEmpty()) {
            if (request.evidence().size() > 10) {
                throw new BadRequestException("Maximum 10 evidence files allowed");
            }
            boolean hasSpace = request.evidence().stream().anyMatch(e -> e.type() == EvidenceType.SPACE);
            boolean hasMenu = request.evidence().stream().anyMatch(e -> e.type() == EvidenceType.MENU);
            boolean hasCatalog = request.evidence().stream().anyMatch(e -> e.type() == EvidenceType.CATALOG);

            if (requiresFood && (!hasSpace || !hasMenu)) {
                throw new BadRequestException("Café/Food category requires at least one SPACE photo and one MENU photo (BR-15)");
            }
            if (requiresFashion && (!hasSpace || !hasCatalog)) {
                throw new BadRequestException("Fashion category requires at least one SPACE photo and one CATALOG evidence (BR-15)");
            }
            mediaIds = request.evidence().stream().map(EvidenceItem::mediaId).toList();
        } else if (requiresFood) {
            throw new BadRequestException("Café/Food category requires at least one SPACE photo and one MENU photo (BR-15)");
        } else if (requiresFashion) {
            throw new BadRequestException("Fashion category requires at least one SPACE photo and one CATALOG evidence (BR-15)");
        } else if (request.evidenceMediaIds() != null && !request.evidenceMediaIds().isEmpty()) {
            if (request.evidenceMediaIds().size() > 10) {
                throw new BadRequestException("Maximum 10 evidence files allowed");
            }
            mediaIds = request.evidenceMediaIds();
        } else {
            throw new BadRequestException("Evidence media files are required for place verification");
        }

        // 5. Check if already has PENDING request for this page and place
        if (verificationRepository.existsByFanpageIdAndPlaceIdAndStatus(page.getId(), request.placeId(), VerificationStatus.PENDING)) {
            throw new ConflictException("A pending verification already exists for this page and place");
        }

        // 6. Enforce 1:1 Official Fanpage <-> Place invariant (#229)
        if (page.isVerified()) {
            if (request.placeId().equals(page.getOfficialPlaceId())) {
                throw new ConflictException("This fanpage is already the official representative of this place");
            }
            throw new ConflictException("FANPAGE_ALREADY_VERIFIED",
                    "This fanpage is already verified as the official representative of another place");
        }

        // 7. Verify each evidence media item exists, is a valid image, and belongs to applicant or a page manager (#229)
        List<String> verifiedMediaIds = verifyEvidenceMediaIds(mediaIds, page.getId(), userId);

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .fanpageId(page.getId())
                .placeId(request.placeId())
                .applicantId(userId)
                .status(VerificationStatus.PENDING)
                .evidenceMediaIds(verifiedMediaIds)
                .businessCategory(request.businessCategory() != null && !request.businessCategory().isBlank() ? request.businessCategory() : effectiveCategory)
                .businessRegistration(request.businessRegistration())
                .contactPhone(request.contactPhone())
                .contactEmail(request.contactEmail())
                .note(request.note())
                .build();

        return VerificationResponse.from(verificationRepository.save(verification));
    }

    @Transactional(noRollbackFor = ConflictException.class)
    public VerificationResponse reviewDecision(String verificationId, VerificationDecisionRequest request) {
        String adminId = requireAdmin();

        FanpagePlaceVerification verification = verificationRepository.findById(verificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Verification request not found: " + verificationId));

        if (verification.getStatus() != VerificationStatus.PENDING) {
            if ("APPROVE".equalsIgnoreCase(request.action()) && verification.getStatus() == VerificationStatus.APPROVED) {
                return VerificationResponse.from(verification);
            }
            throw new ConflictException("Verification request has already been processed: " + verification.getStatus());
        }

        if (!"APPROVE".equalsIgnoreCase(request.action()) && !"REJECT".equalsIgnoreCase(request.action())) {
            throw new BadRequestException("Unsupported decision action: " + request.action());
        }
        if ("REJECT".equalsIgnoreCase(request.action())) {
            if (request.rejectionReason() == null || request.rejectionReason().isBlank()) {
                throw new BadRequestException("Rejection reason is required when rejecting a verification request");
            }
        }

        Instant now = Instant.now();

        // Advisory lock per placeId to serialize concurrent decisions (Approve & Reject) and prevent race condition
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, "fanpage-place:" + verification.getPlaceId());

        // Re-read fresh status from database after acquiring lock
        VerificationStatus currentStatus = verificationRepository.findStatusById(verificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Verification request not found: " + verificationId));

        if (currentStatus == VerificationStatus.APPROVED) {
            if ("APPROVE".equalsIgnoreCase(request.action())) {
                // The entity was loaded before the advisory lock and may be stale in the L1 cache.
                entityManager.refresh(verification);
                return VerificationResponse.from(verification);
            }
            throw new ConflictException("Verification request has already been processed: " + currentStatus);
        }
        if (currentStatus != VerificationStatus.PENDING) {
            throw new ConflictException("Verification request has already been processed: " + currentStatus);
        }

        if ("APPROVE".equalsIgnoreCase(request.action())) {
            // SE214-60: re-verify Place via GET /api/places/{id} before approving so a closed/relocated
            // Place (409 PLACE_CLOSED) or a non-ACTIVE record_status Place (404 from post-service)
            // cannot receive Official Fanpage status from a stale PENDING request.
            // Intentionally fails closed (503) if post-service is unavailable, matching submitVerification.
            requireVerifiablePlace(verification.getPlaceId());

            // AT-32: Không có hơn 1 official Fanpage hợp lệ trên một Place
            // Check if ANOTHER verification was already approved for this place
            boolean alreadyHasOfficial = verificationRepository.existsByPlaceIdAndStatusAndIdNot(
                    verification.getPlaceId(), VerificationStatus.APPROVED, verificationId);

            if (alreadyHasOfficial) {
                // AT-32: Hồ sơ bị đánh dấu xung đột; không bao giờ có 2 Official Fanpage cùng lúc
                verification.setStatus(VerificationStatus.CONFLICT);
                verification.setRejectionReason("Place already has an active official fanpage. Conflict flagged.");
                verification.setReviewedBy(adminId);
                verification.setReviewedAt(now);
                verificationRepository.save(verification);
                throw new ConflictException("FANPAGE_PLACE_CONFLICT: Place already has an active official fanpage");
            }

            Fanpage page = fanpageRepository.findById(verification.getFanpageId())
                    .orElseThrow(() -> new ResourceNotFoundException("Fanpage not found: " + verification.getFanpageId()));

            // #229: Enforce 1:1 invariant — a Fanpage already verified for another Place cannot be re-verified here.
            if (page.isVerified() && !verification.getPlaceId().equals(page.getOfficialPlaceId())) {
                verification.setStatus(VerificationStatus.CONFLICT);
                verification.setRejectionReason("Fanpage is already verified as the official representative of another place. Conflict flagged.");
                verification.setReviewedBy(adminId);
                verification.setReviewedAt(now);
                verificationRepository.save(verification);
                throw new ConflictException("FANPAGE_ALREADY_VERIFIED",
                        "FANPAGE_PLACE_CONFLICT: Fanpage is already verified as the official representative of another place");
            }

            // The takeover moment is taken after the lock and the Place check, so REVIEWs published while
            // those ran still count as earlier than the takeover.
            Instant approvedAt = Instant.now();

            // Update verification status to APPROVED
            verification.setStatus(VerificationStatus.APPROVED);
            verification.setReviewedBy(adminId);
            verification.setReviewedAt(approvedAt);
            verificationRepository.save(verification);

            // Grant official status to Fanpage
            page.setVerified(true);
            page.setOfficialPlaceId(verification.getPlaceId());
            page.setVerifiedAt(approvedAt);
            fanpageRepository.save(page);

            // Only this first approval announces the takeover; replays returned earlier above.
            FanpagePlaceVerifiedEvent event = new FanpagePlaceVerifiedEvent(verification.getId(), page.getId(),
                    verification.getPlaceId(), adminId, approvedAt);
            afterCommit(() -> sendTakeover(event));

            return VerificationResponse.from(verification);
        } else {
            verification.setStatus(VerificationStatus.REJECTED);
            verification.setRejectionReason(request.rejectionReason());
            verification.setReviewedBy(adminId);
            verification.setReviewedAt(now);
            return VerificationResponse.from(verificationRepository.save(verification));
        }
    }

    public VerificationResponse getVerification(String id) {
        String userId = requireUserId();
        FanpagePlaceVerification verification = verificationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Verification request not found: " + id));
        boolean allowed = CurrentUserContext.hasAdminRole()
                || userId.equals(verification.getApplicantId())
                || pageAdminRepository.findByPageIdAndUserId(verification.getFanpageId(), userId)
                        .map(admin -> admin.getRole() == AdminRole.OWNER || admin.getRole() == AdminRole.ADMIN)
                        .orElse(false);
        if (!allowed) {
            throw new ForbiddenException("Not authorized to view this verification request");
        }
        return VerificationResponse.from(verification);
    }

    public Page<VerificationResponse> listVerifications(VerificationStatus status, Pageable pageable) {
        requireAdmin();
        if (status != null) {
            return verificationRepository.findByStatus(status, pageable).map(VerificationResponse::from);
        }
        return verificationRepository.findAll(pageable).map(VerificationResponse::from);
    }

    public Page<VerificationResponse> myVerifications(Pageable pageable) {
        String userId = requireUserId();
        return verificationRepository.findByApplicantId(userId, pageable).map(VerificationResponse::from);
    }

    public boolean isOfficialFanpage(String fanpageId, String placeId) {
        if (fanpageId == null || placeId == null) return false;
        return fanpageRepository.findById(fanpageId)
                .map(p -> p.isVerified() && placeId.equals(p.getOfficialPlaceId()))
                .orElse(false);
    }

    /**
     * Keeps the existing verified page available at the chosen merge target. The two advisory locks
     * use the same namespace as verification approval so a concurrent approval cannot create two
     * official pages during the transfer.
     */
    @Transactional
    public FanpagePlaceMergeResult mergeOfficialFanpage(String sourcePlaceId, String targetPlaceId) {
        if (sourcePlaceId == null || sourcePlaceId.isBlank() || targetPlaceId == null || targetPlaceId.isBlank()
                || sourcePlaceId.equals(targetPlaceId)) {
            throw new BadRequestException("Source and target Place must be different");
        }
        List.of(sourcePlaceId, targetPlaceId).stream().sorted().forEach(placeId ->
                jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, "fanpage-place:" + placeId));

        Optional<Fanpage> source = fanpageRepository.findByOfficialPlaceIdAndVerifiedTrue(sourcePlaceId);
        Optional<Fanpage> target = fanpageRepository.findByOfficialPlaceIdAndVerifiedTrue(targetPlaceId);
        if (source.isPresent() && target.isPresent()) {
            throw new ConflictException("FANPAGE_PLACE_CONFLICT: both Places have an Official Fanpage");
        }
        if (source.isEmpty()) {
            return new FanpagePlaceMergeResult(target.map(Fanpage::getId).orElse(null), false);
        }

        Fanpage page = source.get();
        profileRepository.deleteByPlaceIdAndFanpageIdNot(targetPlaceId, page.getId());
        profileRepository.flush();
        profileRepository.findById(page.getId()).ifPresent(profile -> {
            if (sourcePlaceId.equals(profile.getPlaceId())) {
                profile.setPlaceId(targetPlaceId);
                profileRepository.save(profile);
            }
        });
        declaredAmenityRepository.movePlaceForFanpage(page.getId(), sourcePlaceId, targetPlaceId);
        promotionRepository.movePlaceForFanpage(page.getId(), sourcePlaceId, targetPlaceId);
        verificationRepository.findByFanpageIdAndPlaceIdAndStatus(page.getId(), sourcePlaceId, VerificationStatus.APPROVED)
                .ifPresent(verification -> {
                    verification.setPlaceId(targetPlaceId);
                    verificationRepository.save(verification);
                });
        page.setOfficialPlaceId(targetPlaceId);
        fanpageRepository.save(page);
        return new FanpagePlaceMergeResult(page.getId(), true);
    }

    public com.socialapp.fanpage.dto.FanpagePlaceAccessResponse getPlaceAccess(
            String fanpageId, String placeId, String userId) {
        if (fanpageId == null || fanpageId.isBlank()) {
            return new com.socialapp.fanpage.dto.FanpagePlaceAccessResponse(false, false, null);
        }
        Optional<Fanpage> pageOpt = fanpageRepository.findById(fanpageId);
        if (pageOpt.isEmpty()) {
            return new com.socialapp.fanpage.dto.FanpagePlaceAccessResponse(false, false, null);
        }
        Fanpage page = pageOpt.get();
        boolean manager = userId != null && !userId.isBlank()
                && pageAdminRepository.findByPageIdAndUserId(fanpageId, userId)
                .map(admin -> admin.getRole() == AdminRole.OWNER
                        || admin.getRole() == AdminRole.ADMIN
                        || admin.getRole() == AdminRole.EDITOR)
                .orElse(false);
        boolean officialForPlace = placeId != null && !placeId.isBlank()
                && page.isVerified()
                && placeId.equals(page.getOfficialPlaceId());
        return new com.socialapp.fanpage.dto.FanpagePlaceAccessResponse(
                officialForPlace, manager, officialForPlace ? page.getName() : null);
    }

    public Optional<Fanpage> getOfficialFanpageForPlace(String placeId) {
        if (placeId == null || placeId.isBlank()) return Optional.empty();
        return verificationRepository.findByPlaceIdAndStatus(placeId, VerificationStatus.APPROVED)
                .flatMap(v -> fanpageRepository.findById(v.getFanpageId()))
                .filter(p -> p.isVerified() && placeId.equals(p.getOfficialPlaceId()));
    }

    private List<String> verifyEvidenceMediaIds(List<String> rawMediaIds, String pageId, String applicantId) {
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String rawId : rawMediaIds) {
            if (rawId == null || rawId.isBlank()) {
                throw new BadRequestException("Evidence media ID must not be blank");
            }
            normalized.add(rawId.trim());
        }
        if (normalized.isEmpty()) {
            throw new BadRequestException("Evidence media files are required for place verification");
        }
        for (String mediaId : normalized) {
            FanpageMediaClient.Media media = fetchEvidenceMediaOrThrow(mediaId);
            String mime = normalizeContentType(media.contentType());
            if (!IMAGE_CONTENT_TYPES.contains(mime)) {
                throw new BadRequestException("Evidence media must be a valid JPEG, PNG, GIF, or WebP image: " + mediaId);
            }
            String ownerId = media.ownerId();
            if (ownerId == null || ownerId.isBlank()
                    || (!applicantId.equals(ownerId) && !isPageManager(pageId, ownerId))) {
                throw new ForbiddenException("Evidence media must belong to the applicant or a manager of this fanpage");
            }
        }
        return new ArrayList<>(normalized);
    }

    private FanpageMediaClient.Media fetchEvidenceMediaOrThrow(String mediaId) {
        try {
            ApiResponse<FanpageMediaClient.Media> response = mediaClient.get(mediaId);
            FanpageMediaClient.Media media = response != null && response.success() ? response.data() : null;
            if (media == null || !mediaId.equals(media.id())) {
                throw new BadRequestException("Evidence media not found: " + mediaId);
            }
            return media;
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
            for (Throwable cause = ex; cause != null && seen.add(cause); cause = cause.getCause()) {
                if (cause instanceof FeignException.NotFound || (cause instanceof FeignException feign && feign.status() == 404)) {
                    throw new BadRequestException("Evidence media not found: " + mediaId);
                }
            }
            log.error("Media lookup error for evidence {}: {}", mediaId, ex.getMessage(), ex);
            throw new ServiceUnavailableException("Cannot verify evidence media: Media service is temporarily unavailable");
        }
    }

    private boolean isPageManager(String pageId, String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        return pageAdminRepository.findByPageIdAndUserId(pageId, userId)
                .map(admin -> admin.getRole() == AdminRole.OWNER
                        || admin.getRole() == AdminRole.ADMIN
                        || admin.getRole() == AdminRole.EDITOR)
                .orElse(false);
    }

    private static String normalizeContentType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int semi = contentType.indexOf(';');
        String base = semi >= 0 ? contentType.substring(0, semi) : contentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Verifies via GET /api/places/{id} (which filters record_status = 'ACTIVE', returning 404 for
     * ARCHIVED/MERGED Places) that the Place exists and its businessStatus is not PERMANENTLY_CLOSED
     * or RELOCATED. Fails closed with 503 if post-service cannot be reached.
     */
    private PlaceClient.PlaceDto requireVerifiablePlace(String placeId) {
        try {
            ApiResponse<PlaceClient.PlaceDto> placeResp = placeClient.getPlace(placeId);
            if (placeResp == null || placeResp.data() == null) {
                throw new ResourceNotFoundException("Place not found: " + placeId);
            }
            PlaceClient.PlaceDto place = placeResp.data();
            if ("PERMANENTLY_CLOSED".equalsIgnoreCase(place.businessStatus())
                    || "RELOCATED".equalsIgnoreCase(place.businessStatus())) {
                throw new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED,
                        "Cannot verify a closed or relocated place");
            }
            return place;
        } catch (ResourceNotFoundException | ConflictException ex) {
            throw ex;
        } catch (Exception ex) {
            var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
            for (Throwable cause = ex; cause != null && seen.add(cause); cause = cause.getCause()) {
                if (cause instanceof FeignException.NotFound || (cause instanceof FeignException feign && feign.status() == 404)) {
                    throw new ResourceNotFoundException("Place not found: " + placeId);
                }
            }
            log.error("Place lookup error for place {}: {}", placeId, ex.getMessage(), ex);
            throw new ServiceUnavailableException("Cannot verify place: Place service is temporarily unavailable");
        }
    }

    /**
     * A rolled-back approval must not tell anyone that the Fanpage took over the Place.
     */
    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    /**
     * Runs after the approval committed, so a failing send is logged rather than turning the saved
     * approval into an error response. {@code send} usually reports broker or metadata errors (such as
     * a missing topic) through the returned future, not by throwing, so both paths are logged.
     */
    private void sendTakeover(FanpagePlaceVerifiedEvent event) {
        try {
            CompletableFuture<SendResult<String, Object>> result =
                    kafkaTemplate.send(KafkaTopics.FANPAGE_PLACE_VERIFIED, event.placeId(), event);
            if (result != null) {
                result.whenComplete((sent, failure) -> {
                    if (failure != null) {
                        logTakeoverSendFailure(event, failure);
                    }
                });
            }
        } catch (RuntimeException failure) {
            logTakeoverSendFailure(event, failure);
        }
    }

    private static void logTakeoverSendFailure(FanpagePlaceVerifiedEvent event, Throwable failure) {
        log.error("Fanpage takeover event for verification {} (place {}) could not be sent after the approval committed",
                event.verificationId(), event.placeId(), failure);
    }

    private boolean isFood(String category) {
        if (category == null) return false;
        String cat = category.toLowerCase();
        return cat.contains("caf") || cat.contains("food") || cat.contains("quán") || cat.contains("nhà hàng") || cat.contains("ẩm thực");
    }

    private boolean isFashion(String category) {
        if (category == null) return false;
        String cat = category.toLowerCase();
        return cat.contains("fashion") || cat.contains("thời trang") || cat.contains("quần áo");
    }

    private String requireUserId() {
        String userId = CurrentUserContext.getUserId();
        if (userId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        return userId;
    }

    private String requireAdmin() {
        String userId = requireUserId();
        if (!CurrentUserContext.hasAdminRole()) {
            throw new ForbiddenException("Admin access required");
        }
        return userId;
    }
}
