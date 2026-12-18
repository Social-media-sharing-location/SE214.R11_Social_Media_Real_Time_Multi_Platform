package com.socialapp.fanpage.service;

import com.socialapp.common.dto.ApiResponse;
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
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import feign.FeignException;
import feign.Request;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.socialapp.common.event.FanpagePlaceVerifiedEvent;
import com.socialapp.common.event.KafkaTopics;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FanpageVerificationServiceTest {

    @Mock
    private FanpageRepository fanpageRepository;

    @Mock
    private PageAdminRepository pageAdminRepository;

    @Mock
    private FanpagePlaceVerificationRepository verificationRepository;

    @Mock
    private com.socialapp.fanpage.repository.FanpageSelfDeclaredProfileRepository profileRepository;

    @Mock
    private com.socialapp.fanpage.repository.FanpageDeclaredAmenityRepository declaredAmenityRepository;

    @Mock
    private com.socialapp.fanpage.repository.FanpagePromotionRepository promotionRepository;

    @Mock
    private PlaceClient placeClient;

    @Mock
    private FanpageMediaClient mediaClient;

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private EntityManager entityManager;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @InjectMocks
    private FanpageVerificationService verificationService;

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    private Fanpage createPage(String id, String ownerId) {
        return Fanpage.builder()
                .id(id)
                .name("Cafe Highland")
                .category("Food & Beverage")
                .ownerId(ownerId)
                .verified(false)
                .build();
    }

    private PageAdmin createAdmin(String pageId, String userId, AdminRole role) {
        return PageAdmin.builder()
                .pageId(pageId)
                .userId(userId)
                .role(role)
                .build();
    }

    // ==========================================
    // UNIT U1: Submit Verification Tests
    // ==========================================

    @Test
    void submitVerification_validRequest_createsPendingRecord() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));
        when(verificationRepository.existsByFanpageIdAndPlaceIdAndStatus("page-1", "place-1", VerificationStatus.PENDING))
                .thenReturn(false);
        when(mediaClient.get("media-space-1")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("media-space-1", "user-owner", "/api/media/media-space-1/content/a.jpg", "image/jpeg", "PAGE")));
        when(mediaClient.get("media-menu-1")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("media-menu-1", "user-owner", "/api/media/media-menu-1/content/b.png", "image/png", "PAGE")));
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> {
            FanpagePlaceVerification saved = inv.getArgument(0);
            saved.setId("verif-1");
            return saved;
        });

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1",
                "place-1",
                "Café",
                null,
                List.of(
                        new EvidenceItem("media-space-1", EvidenceType.SPACE),
                        new EvidenceItem("media-menu-1", EvidenceType.MENU)
                ),
                "DKKD-12345",
                "0901234567",
                "owner@cafe.com",
                "Đại diện chi nhánh Highland"
        );

        VerificationResponse response = verificationService.submitVerification(request);

        assertThat(response.id()).isEqualTo("verif-1");
        assertThat(response.fanpageId()).isEqualTo("page-1");
        assertThat(response.placeId()).isEqualTo("place-1");
        assertThat(response.applicantId()).isEqualTo("user-owner");
        assertThat(response.status()).isEqualTo(VerificationStatus.PENDING);
        assertThat(response.evidenceMediaIds()).containsExactly("media-space-1", "media-menu-1");

        ArgumentCaptor<FanpagePlaceVerification> captor = ArgumentCaptor.forClass(FanpagePlaceVerification.class);
        verify(verificationRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(VerificationStatus.PENDING);
        // SE214-66: a pending request is not a takeover.
        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    void submitVerification_unauthenticated_throwsUnauthorized() {
        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "General", List.of("media-1"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void submitVerification_callerNotOwner_throwsForbidden() {
        CurrentUserContext.setForTests("admin-user", List.of("USER"));
        Fanpage page = createPage("page-1", "other-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "admin-user"))
                .thenReturn(Optional.of(createAdmin("page-1", "admin-user", AdminRole.ADMIN)));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "General", List.of("media-1"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Only page owner may apply");

        verify(verificationRepository, never()).save(any());
    }

    @Test
    void submitVerification_placeNotFound_throwsNotFound() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));

        Request feignReq = Request.create(Request.HttpMethod.GET, "/api/places/non-existent", Collections.emptyMap(), null, null, null);
        when(placeClient.getPlace("non-existent")).thenThrow(new FeignException.NotFound("Not found", feignReq, null, null));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "non-existent", "General", List.of("media-1"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Place not found");
    }

    @Test
    void submitVerification_permanentlyClosedPlace_throwsConflict() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("closed-place")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("closed-place", "Closed Place", "cat-1", "PERMANENTLY_CLOSED")));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "closed-place", "General", List.of("media-1"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getMessage()).contains("Cannot verify a closed or relocated place");
                    assertThat(ex.getCode()).isEqualTo("PLACE_CLOSED");
                });
    }

    @Test
    void submitVerification_relocatedPlace_throwsPlaceClosedConflict() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("relocated-place")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("relocated-place", "Relocated Place", "cat-1", "RELOCATED")));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "relocated-place", "General", List.of("media-1"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getMessage()).contains("Cannot verify a closed or relocated place");
                    assertThat(ex.getCode()).isEqualTo("PLACE_CLOSED");
                });

        verify(verificationRepository, never()).save(any());
    }

    @Test
    void submitVerification_missingEvidence_throwsBadRequest() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "General Store", "general-cat", "ACTIVE")));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "General", Collections.emptyList(), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Evidence media files are required");
    }

    @Test
    void submitVerification_foodCategoryMissingMenu_throwsBadRequest() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));

        // BR-15: Café/Food requires at least one SPACE photo and one MENU photo
        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "Café/Food", null,
                List.of(new EvidenceItem("only-space-photo", EvidenceType.SPACE)),
                null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Café/Food category requires at least one SPACE photo and one MENU photo");
    }

    @Test
    void submitVerification_foodPlace_emptyBusinessCategory_usesPlaceCategoryAndRequiresMenu() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe", "ACTIVE")));

        // businessCategory is empty, only SPACE evidence provided
        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", null, null,
                List.of(new EvidenceItem("m-space", EvidenceType.SPACE)),
                null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Café/Food category requires at least one SPACE photo and one MENU photo");
    }

    @Test
    void submitVerification_foodPlace_rawMediaIdsOnly_throwsBadRequest() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe", "ACTIVE")));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", null, List.of("m1", "m2"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Café/Food category requires at least one SPACE photo and one MENU photo");
    }

    @Test
    void submitVerification_fashionPlace_emptyBusinessCategory_usesPlaceCategoryAndRequiresCatalog() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Zara", "fashion-store", "ACTIVE")));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", null, null,
                List.of(new EvidenceItem("m-space", EvidenceType.SPACE)),
                null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Fashion category requires at least one SPACE photo and one CATALOG evidence");
    }

    @Test
    void submitVerification_duplicatePendingRequest_throwsConflict() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));
        when(verificationRepository.existsByFanpageIdAndPlaceIdAndStatus("page-1", "place-1", VerificationStatus.PENDING))
                .thenReturn(true);

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "General", null,
                List.of(new EvidenceItem("m-space", EvidenceType.SPACE), new EvidenceItem("m-menu", EvidenceType.MENU)),
                null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("pending verification already exists");
    }

    @Test
    void submitVerification_placeServiceError_throwsServiceUnavailable() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));

        Request feignReq = Request.create(Request.HttpMethod.GET, "/api/places/place-err", Collections.emptyMap(), null, null, null);
        when(placeClient.getPlace("place-err")).thenThrow(new FeignException.InternalServerError("500 Server Error", feignReq, null, null));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-err", "General", List.of("media-1"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessageContaining("Cannot verify place: Place service is temporarily unavailable");

        verify(verificationRepository, never()).save(any());
    }

    @Test
    void submitVerification_structuredEvidence_foodMissingMenu_throwsBadRequest() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "Café/Food", null,
                List.of(new EvidenceItem("m-space", EvidenceType.SPACE)),
                null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Café/Food category requires at least one SPACE photo and one MENU photo");
    }

    @Test
    void submitVerification_structuredEvidence_fashionMissingCatalog_throwsBadRequest() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Zara", "fashion-cat", "ACTIVE")));

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "Fashion", null,
                List.of(new EvidenceItem("m-space", EvidenceType.SPACE)),
                null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Fashion category requires at least one SPACE photo and one CATALOG evidence");
    }

    @Test
    void submitVerification_structuredEvidence_validFood_createsPending() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));
        when(verificationRepository.existsByFanpageIdAndPlaceIdAndStatus("page-1", "place-1", VerificationStatus.PENDING))
                .thenReturn(false);
        when(mediaClient.get("m-space")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-space", "user-owner", "/api/media/m-space/content/s.jpg", "image/jpeg", "PAGE")));
        when(mediaClient.get("m-menu")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-menu", "user-owner", "/api/media/m-menu/content/m.webp", "image/webp", "PAGE")));
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> {
            FanpagePlaceVerification saved = inv.getArgument(0);
            saved.setId("verif-food");
            return saved;
        });

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "Café/Food", null,
                List.of(
                        new EvidenceItem("m-space", EvidenceType.SPACE),
                        new EvidenceItem("m-menu", EvidenceType.MENU)
                ),
                null, null, null, null);

        VerificationResponse res = verificationService.submitVerification(request);
        assertThat(res.id()).isEqualTo("verif-food");
        assertThat(res.evidenceMediaIds()).containsExactly("m-space", "m-menu");
    }

    // ==========================================
    // UNIT U2: Review Decision & Conflict Tests (AT-32)
    // ==========================================

    @Test
    void reviewDecision_approve_noConflict_marksApprovedAndUpdatesFanpage() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        Fanpage page = createPage("page-1", "owner-1");
        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));
        when(verificationRepository.findStatusById("verif-1")).thenReturn(Optional.of(VerificationStatus.PENDING));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));
        when(verificationRepository.existsByPlaceIdAndStatusAndIdNot("place-1", VerificationStatus.APPROVED, "verif-1")).thenReturn(false);
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fanpageRepository.save(any(Fanpage.class))).thenAnswer(inv -> inv.getArgument(0));

        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);
        VerificationResponse response = verificationService.reviewDecision("verif-1", request);

        assertThat(response.status()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(response.reviewedBy()).isEqualTo("admin-user");
        assertThat(response.reviewedAt()).isNotNull();

        assertThat(page.isVerified()).isTrue();
        assertThat(page.getOfficialPlaceId()).isEqualTo("place-1");
        assertThat(page.getVerifiedAt()).isNotNull();

        verify(fanpageRepository).save(page);
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.FANPAGE_PLACE_VERIFIED), eq("place-1"), event.capture());
        assertThat(event.getValue()).isInstanceOfSatisfying(FanpagePlaceVerifiedEvent.class, takeover -> {
            assertThat(takeover.verificationId()).isEqualTo("verif-1");
            assertThat(takeover.fanpageId()).isEqualTo("page-1");
            assertThat(takeover.placeId()).isEqualTo("place-1");
            assertThat(takeover.reviewedBy()).isEqualTo("admin-user");
            assertThat(takeover.verifiedAt()).isEqualTo(page.getVerifiedAt());
        });
    }

    private FanpagePlaceVerification stubApprovablePending(Fanpage page) {
        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1").fanpageId(page.getId()).placeId("place-1").applicantId("owner-1")
                .status(VerificationStatus.PENDING).build();
        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));
        when(verificationRepository.findStatusById("verif-1")).thenReturn(Optional.of(VerificationStatus.PENDING));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));
        when(verificationRepository.existsByPlaceIdAndStatusAndIdNot("place-1", VerificationStatus.APPROVED, "verif-1")).thenReturn(false);
        when(fanpageRepository.findById(page.getId())).thenReturn(Optional.of(page));
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fanpageRepository.save(any(Fanpage.class))).thenAnswer(inv -> inv.getArgument(0));
        return verification;
    }

    /** SE214-66: the takeover is announced only once the approval has committed. */
    @Test
    void reviewDecision_approveInTransaction_announcesTakeoverOnlyAfterCommit() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        stubApprovablePending(createPage("page-1", "owner-1"));
        TransactionSynchronizationManager.initSynchronization();
        try {
            verificationService.reviewDecision("verif-1", new VerificationDecisionRequest("APPROVE", null));
            verifyNoInteractions(kafkaTemplate);

            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCommit();
            }
            verify(kafkaTemplate).send(eq(KafkaTopics.FANPAGE_PLACE_VERIFIED), eq("place-1"), any(FanpagePlaceVerifiedEvent.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** SE214-66: Kafka failing after the commit must not turn the saved approval into an error. */
    @Test
    void reviewDecision_approve_sendFailureAfterCommitStillReturnsApproved() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        stubApprovablePending(createPage("page-1", "owner-1"));
        when(kafkaTemplate.send(eq(KafkaTopics.FANPAGE_PLACE_VERIFIED), eq("place-1"), any()))
                .thenThrow(new IllegalStateException("Kafka unreachable"));

        ListAppender<ILoggingEvent> logs = captureServiceLogs();
        try {
            VerificationResponse response = verificationService.reviewDecision("verif-1", new VerificationDecisionRequest("APPROVE", null));

            assertThat(response.status()).isEqualTo(VerificationStatus.APPROVED);
            assertTakeoverSendFailureLogged(logs, "Kafka unreachable");
        } finally {
            releaseServiceLogs(logs);
        }
    }

    /** SE214-66: broker/metadata errors (e.g. a missing topic) arrive through the future and are still logged. */
    @Test
    void reviewDecision_approve_asyncSendFailureIsLoggedAndStillReturnsApproved() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        stubApprovablePending(createPage("page-1", "owner-1"));
        when(kafkaTemplate.send(eq(KafkaTopics.FANPAGE_PLACE_VERIFIED), eq("place-1"), any()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("UNKNOWN_TOPIC_OR_PARTITION")));

        ListAppender<ILoggingEvent> logs = captureServiceLogs();
        try {
            VerificationResponse response = verificationService.reviewDecision("verif-1", new VerificationDecisionRequest("APPROVE", null));

            assertThat(response.status()).isEqualTo(VerificationStatus.APPROVED);
            assertTakeoverSendFailureLogged(logs, "UNKNOWN_TOPIC_OR_PARTITION");
        } finally {
            releaseServiceLogs(logs);
        }
    }

    private static ListAppender<ILoggingEvent> captureServiceLogs() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ((Logger) LoggerFactory.getLogger(FanpageVerificationService.class)).addAppender(appender);
        return appender;
    }

    private static void releaseServiceLogs(ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(FanpageVerificationService.class)).detachAppender(appender);
        appender.stop();
    }

    private static void assertTakeoverSendFailureLogged(ListAppender<ILoggingEvent> logs, String cause) {
        assertThat(logs.list).anySatisfy(entry -> {
            assertThat(entry.getLevel()).isEqualTo(Level.ERROR);
            assertThat(entry.getFormattedMessage()).contains("Fanpage takeover event for verification verif-1");
            assertThat(entry.getThrowableProxy()).isNotNull();
            assertThat(entry.getThrowableProxy().getMessage()).isEqualTo(cause);
        });
    }

    /** SE214-66: a rolled-back approval tells no REVIEW author anything. */
    @Test
    void reviewDecision_approveRolledBack_announcesNothing() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        stubApprovablePending(createPage("page-1", "owner-1"));
        TransactionSynchronizationManager.initSynchronization();
        try {
            verificationService.reviewDecision("verif-1", new VerificationDecisionRequest("APPROVE", null));
            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verifyNoInteractions(kafkaTemplate);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void reviewDecision_approve_conflictExists_marksConflictAndThrows409_AT32() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        FanpagePlaceVerification secondVerification = FanpagePlaceVerification.builder()
                .id("verif-2")
                .fanpageId("page-2")
                .placeId("place-1")
                .applicantId("owner-2")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-2")).thenReturn(Optional.of(secondVerification));
        when(verificationRepository.findStatusById("verif-2")).thenReturn(Optional.of(VerificationStatus.PENDING));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "Highland Coffee", "cafe-cat", "ACTIVE")));
        // Place already has an approved official fanpage from another verification!
        when(verificationRepository.existsByPlaceIdAndStatusAndIdNot("place-1", VerificationStatus.APPROVED, "verif-2")).thenReturn(true);
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> inv.getArgument(0));

        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);

        // AT-32: Hồ sơ bị đánh dấu xung đột; không bao giờ có 2 Official Fanpage cùng lúc
        assertThatThrownBy(() -> verificationService.reviewDecision("verif-2", request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("FANPAGE_PLACE_CONFLICT");

        assertThat(secondVerification.getStatus()).isEqualTo(VerificationStatus.CONFLICT);
        assertThat(secondVerification.getRejectionReason()).contains("Place already has an active official fanpage");
        assertThat(secondVerification.getReviewedBy()).isEqualTo("admin-user");

        verify(verificationRepository).save(secondVerification);
        // Fanpage is NOT updated to verified
        verify(fanpageRepository, never()).save(any());
        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    void reviewDecision_approve_permanentlyClosedPlace_throwsPlaceClosedWithoutGrantingOfficial() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-closed")
                .fanpageId("page-1")
                .placeId("closed-place")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-closed")).thenReturn(Optional.of(verification));
        when(verificationRepository.findStatusById("verif-closed")).thenReturn(Optional.of(VerificationStatus.PENDING));
        when(placeClient.getPlace("closed-place")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("closed-place", "Closed Place", "cat-1", "PERMANENTLY_CLOSED")));

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-closed", new VerificationDecisionRequest("APPROVE", null)))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo("PLACE_CLOSED");
                    assertThat(ex.getMessage()).contains("Cannot verify a closed or relocated place");
                });

        assertThat(verification.getStatus()).isEqualTo(VerificationStatus.PENDING);
        verify(verificationRepository, never()).save(any());
        verify(fanpageRepository, never()).save(any());
    }

    @Test
    void reviewDecision_approve_relocatedPlace_throwsPlaceClosedWithoutGrantingOfficial() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-relocated")
                .fanpageId("page-1")
                .placeId("relocated-place")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-relocated")).thenReturn(Optional.of(verification));
        when(verificationRepository.findStatusById("verif-relocated")).thenReturn(Optional.of(VerificationStatus.PENDING));
        when(placeClient.getPlace("relocated-place")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("relocated-place", "Relocated Place", "cat-1", "RELOCATED")));

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-relocated", new VerificationDecisionRequest("APPROVE", null)))
                .isInstanceOfSatisfying(ConflictException.class, ex -> assertThat(ex.getCode()).isEqualTo("PLACE_CLOSED"));

        verify(verificationRepository, never()).save(any());
        verify(fanpageRepository, never()).save(any());
    }

    @Test
    void reviewDecision_approve_archivedOrMissingPlace_throwsNotFoundWithoutGrantingOfficial() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-archived")
                .fanpageId("page-1")
                .placeId("archived-place")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-archived")).thenReturn(Optional.of(verification));
        when(verificationRepository.findStatusById("verif-archived")).thenReturn(Optional.of(VerificationStatus.PENDING));
        Request feignReq = Request.create(Request.HttpMethod.GET, "/api/places/archived-place", Collections.emptyMap(), null, null, null);
        when(placeClient.getPlace("archived-place")).thenThrow(new FeignException.NotFound("404", feignReq, null, null));

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-archived", new VerificationDecisionRequest("APPROVE", null)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Place not found");

        verify(verificationRepository, never()).save(any());
        verify(fanpageRepository, never()).save(any());
    }

    @Test
    void reviewDecision_reject_marksRejectedWithReason() {
        CurrentUserContext.setForTests("admin-user", List.of("ROLE_ADMIN"));

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));
        when(verificationRepository.findStatusById("verif-1")).thenReturn(Optional.of(VerificationStatus.PENDING));
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> inv.getArgument(0));

        VerificationDecisionRequest request = new VerificationDecisionRequest("REJECT", "Insufficient evidence of physical branch");
        VerificationResponse response = verificationService.reviewDecision("verif-1", request);

        assertThat(response.status()).isEqualTo(VerificationStatus.REJECTED);
        assertThat(response.rejectionReason()).isEqualTo("Insufficient evidence of physical branch");
        assertThat(response.reviewedBy()).isEqualTo("admin-user");

        verify(fanpageRepository, never()).save(any());
        verifyNoInteractions(kafkaTemplate);
        InOrder decisionOrder = inOrder(verificationRepository, jdbcTemplate);
        decisionOrder.verify(verificationRepository).findById("verif-1");
        decisionOrder.verify(jdbcTemplate).query(eq("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))"),
                any(org.springframework.jdbc.core.RowCallbackHandler.class), eq("fanpage-place:place-1"));
        decisionOrder.verify(verificationRepository).findStatusById("verif-1");
    }

    @Test
    void reviewDecision_rejectAfterApproved_throwsConflict() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));
        // After lock, status in DB is APPROVED because another admin approved concurrently
        when(verificationRepository.findStatusById("verif-1")).thenReturn(Optional.of(VerificationStatus.APPROVED));

        VerificationDecisionRequest request = new VerificationDecisionRequest("REJECT", "Late rejection");

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-1", request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already been processed: APPROVED");

        verify(verificationRepository, never()).save(any());
        InOrder decisionOrder = inOrder(verificationRepository, jdbcTemplate);
        decisionOrder.verify(verificationRepository).findById("verif-1");
        decisionOrder.verify(jdbcTemplate).query(eq("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))"),
                any(org.springframework.jdbc.core.RowCallbackHandler.class), eq("fanpage-place:place-1"));
        decisionOrder.verify(verificationRepository).findStatusById("verif-1");
    }

    @Test
    void reviewDecision_approveAfterRejected_throwsConflict() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));
        // After lock, status in DB is REJECTED because another admin rejected concurrently
        when(verificationRepository.findStatusById("verif-1")).thenReturn(Optional.of(VerificationStatus.REJECTED));

        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-1", request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already been processed: REJECTED");

        verify(verificationRepository, never()).save(any());
        InOrder decisionOrder = inOrder(verificationRepository, jdbcTemplate);
        decisionOrder.verify(verificationRepository).findById("verif-1");
        decisionOrder.verify(jdbcTemplate).query(eq("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))"),
                any(org.springframework.jdbc.core.RowCallbackHandler.class), eq("fanpage-place:place-1"));
        decisionOrder.verify(verificationRepository).findStatusById("verif-1");
    }

    @Test
    void reviewDecision_rejectWithoutReason_throwsBadRequest() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));

        VerificationDecisionRequest request = new VerificationDecisionRequest("REJECT", "   ");

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-1", request))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Rejection reason is required");
    }

    @Test
    void reviewDecision_nonAdminCaller_throwsForbidden() {
        CurrentUserContext.setForTests("normal-user", List.of("USER"));

        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-1", request))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Admin access required");
    }

    @Test
    void reviewDecision_alreadyProcessedRecord_rejected_throwsConflict() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        FanpagePlaceVerification alreadyRejected = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.REJECTED)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(alreadyRejected));

        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-1", request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already been processed");
    }

    @Test
    void reviewDecision_repeatedApprove_returnsExistingApproved_idempotent() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        FanpagePlaceVerification alreadyApproved = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.APPROVED)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(alreadyApproved));

        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);
        VerificationResponse response = verificationService.reviewDecision("verif-1", request);

        assertThat(response.status()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(response.id()).isEqualTo("verif-1");
        verify(verificationRepository, never()).save(any());
        verify(fanpageRepository, never()).save(any());
        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    void reviewDecision_concurrentApproval_sameRecord_keepsApproved_idempotent() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        FanpagePlaceVerification committedApproved = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("owner-1")
                .status(VerificationStatus.APPROVED)
                .build();

        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));
        // After lock, fresh status in DB is now APPROVED because thread 1 already committed
        when(verificationRepository.findStatusById("verif-1")).thenReturn(Optional.of(VerificationStatus.APPROVED));
        org.mockito.Mockito.doAnswer(invocation -> {
            verification.setStatus(committedApproved.getStatus());
            verification.setReviewedBy("other-admin");
            verification.setReviewedAt(Instant.parse("2026-11-25T00:00:00Z"));
            return null;
        }).when(entityManager).refresh(verification);

        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);
        VerificationResponse response = verificationService.reviewDecision("verif-1", request);

        assertThat(response.status()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(response.id()).isEqualTo("verif-1");
        assertThat(response.reviewedBy()).isEqualTo("other-admin");
        verify(entityManager).refresh(verification);
        // Verify verification is NOT marked CONFLICT and fanpage is NOT modified again
        verify(verificationRepository, never()).save(any());
        verify(fanpageRepository, never()).save(any());
        verifyNoInteractions(kafkaTemplate);

        InOrder decisionOrder = inOrder(verificationRepository, jdbcTemplate, entityManager);
        decisionOrder.verify(verificationRepository).findById("verif-1");
        decisionOrder.verify(jdbcTemplate).query(eq("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))"),
                any(org.springframework.jdbc.core.RowCallbackHandler.class), eq("fanpage-place:place-1"));
        decisionOrder.verify(verificationRepository).findStatusById("verif-1");
        decisionOrder.verify(entityManager).refresh(verification);
    }

    // ==========================================
    // Query / Lookup Tests
    // ==========================================

    @Test
    void isOfficialFanpage_verifiedMatches_returnsTrue() {
        Fanpage page = createPage("page-1", "owner-1");
        page.setVerified(true);
        page.setOfficialPlaceId("place-1");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));

        assertThat(verificationService.isOfficialFanpage("page-1", "place-1")).isTrue();
        assertThat(verificationService.isOfficialFanpage("page-1", "other-place")).isFalse();
    }

    @Test
    void isOfficialFanpage_unverified_returnsFalse() {
        Fanpage page = createPage("page-1", "owner-1");
        page.setVerified(false);

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));

        assertThat(verificationService.isOfficialFanpage("page-1", "place-1")).isFalse();
    }

    @Test
    void mergeOfficialFanpage_movesPromotionsAndDeclaredAmenitiesToTargetPlace() {
        Fanpage page = createPage("page-1", "owner-1");
        page.setVerified(true);
        page.setOfficialPlaceId("place-source");

        when(fanpageRepository.findByOfficialPlaceIdAndVerifiedTrue("place-source")).thenReturn(Optional.of(page));
        when(fanpageRepository.findByOfficialPlaceIdAndVerifiedTrue("place-target")).thenReturn(Optional.empty());
        when(profileRepository.findById("page-1")).thenReturn(Optional.empty());
        when(verificationRepository.findByFanpageIdAndPlaceIdAndStatus("page-1", "place-source", VerificationStatus.APPROVED))
                .thenReturn(Optional.empty());

        var result = verificationService.mergeOfficialFanpage("place-source", "place-target");

        assertThat(result.officialFanpageId()).isEqualTo("page-1");
        assertThat(result.transferred()).isTrue();
        assertThat(page.getOfficialPlaceId()).isEqualTo("place-target");
        verify(declaredAmenityRepository).movePlaceForFanpage("page-1", "place-source", "place-target");
        verify(promotionRepository).movePlaceForFanpage("page-1", "place-source", "place-target");
        verify(fanpageRepository).save(page);
    }

    @Test
    void getVerification_allowsSystemAdminApplicantAndPageOwnerOrAdmin() {
        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("applicant-1")
                .status(VerificationStatus.PENDING)
                .build();
        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));

        CurrentUserContext.setForTests("sys-admin", List.of("ADMIN"));
        assertThat(verificationService.getVerification("verif-1").id()).isEqualTo("verif-1");

        CurrentUserContext.setForTests("applicant-1", List.of("USER"));
        assertThat(verificationService.getVerification("verif-1").id()).isEqualTo("verif-1");

        CurrentUserContext.setForTests("page-owner", List.of("USER"));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "page-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "page-owner", AdminRole.OWNER)));
        assertThat(verificationService.getVerification("verif-1").id()).isEqualTo("verif-1");

        CurrentUserContext.setForTests("page-admin", List.of("USER"));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "page-admin"))
                .thenReturn(Optional.of(createAdmin("page-1", "page-admin", AdminRole.ADMIN)));
        assertThat(verificationService.getVerification("verif-1").id()).isEqualTo("verif-1");
    }

    @Test
    void getVerification_rejectsUnauthenticatedEditorAndOutsider() {
        assertThatThrownBy(() -> verificationService.getVerification("verif-1"))
                .isInstanceOf(UnauthorizedException.class);

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-1")
                .fanpageId("page-1")
                .placeId("place-1")
                .applicantId("applicant-1")
                .status(VerificationStatus.PENDING)
                .build();
        when(verificationRepository.findById("verif-1")).thenReturn(Optional.of(verification));

        CurrentUserContext.setForTests("page-editor", List.of("USER"));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "page-editor"))
                .thenReturn(Optional.of(createAdmin("page-1", "page-editor", AdminRole.EDITOR)));
        assertThatThrownBy(() -> verificationService.getVerification("verif-1"))
                .isInstanceOf(ForbiddenException.class);

        CurrentUserContext.setForTests("outsider", List.of("USER"));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "outsider"))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> verificationService.getVerification("verif-1"))
                .isInstanceOf(ForbiddenException.class);
    }

    // ==========================================
    // #229: 1:1 Invariant & Evidence Media Checks
    // ==========================================

    @Test
    void submitVerification_pageAlreadyVerifiedForAnotherPlace_throwsConflict() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");
        page.setVerified(true);
        page.setOfficialPlaceId("place-old");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-new")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-new", "New Store", "general-cat", "ACTIVE")));
        when(verificationRepository.existsByFanpageIdAndPlaceIdAndStatus("page-1", "place-new", VerificationStatus.PENDING))
                .thenReturn(false);

        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-new", "General", List.of("m-1"), null, null, null, null);

        assertThatThrownBy(() -> verificationService.submitVerification(request))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already verified");
        verify(verificationRepository, never()).save(any());
        verifyNoInteractions(mediaClient);
    }

    @Test
    void submitVerification_evidenceMediaMissingOrNonImageOrForeign_isRejected() {
        CurrentUserContext.setForTests("user-owner", List.of("USER"));
        Fanpage page = createPage("page-1", "user-owner");

        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "user-owner"))
                .thenReturn(Optional.of(createAdmin("page-1", "user-owner", AdminRole.OWNER)));
        when(placeClient.getPlace("place-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-1", "General Store", "general-cat", "ACTIVE")));
        when(verificationRepository.existsByFanpageIdAndPlaceIdAndStatus("page-1", "place-1", VerificationStatus.PENDING))
                .thenReturn(false);

        // 1. Missing media (404) -> 400 BadRequest
        Request req = Request.create(Request.HttpMethod.GET, "/api/media/missing", Collections.emptyMap(), null, null, null);
        when(mediaClient.get("missing")).thenThrow(new FeignException.NotFound("404", req, null, null));
        assertThatThrownBy(() -> verificationService.submitVerification(new SubmitVerificationRequest(
                "page-1", "place-1", "General", List.of("missing"), null, null, null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Evidence media not found");

        // 2. Non-image MIME -> 400 BadRequest
        when(mediaClient.get("pdf-1")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("pdf-1", "user-owner", "/api/media/pdf-1/content/doc.pdf", "application/pdf", "PAGE")));
        assertThatThrownBy(() -> verificationService.submitVerification(new SubmitVerificationRequest(
                "page-1", "place-1", "General", List.of("pdf-1"), null, null, null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("valid JPEG, PNG, GIF, or WebP");

        // 3. Foreign owner (not applicant and not page manager) -> 403 Forbidden
        when(mediaClient.get("foreign-img")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("foreign-img", "stranger-9", "/api/media/foreign-img/content/a.jpg", "image/jpeg", "PAGE")));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "stranger-9")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> verificationService.submitVerification(new SubmitVerificationRequest(
                "page-1", "place-1", "General", List.of("foreign-img"), null, null, null, null)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("must belong to the applicant or a manager");

        // 4. Media uploaded by another manager of the page -> accepted
        when(mediaClient.get("mgr-img")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("mgr-img", "admin-2", "/api/media/mgr-img/content/a.jpg", "image/jpeg", "PAGE")));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "admin-2"))
                .thenReturn(Optional.of(createAdmin("page-1", "admin-2", AdminRole.ADMIN)));
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> {
            FanpagePlaceVerification saved = inv.getArgument(0);
            saved.setId("verif-mgr");
            return saved;
        });

        VerificationResponse res = verificationService.submitVerification(new SubmitVerificationRequest(
                "page-1", "place-1", "General", List.of("mgr-img"), null, null, null, null));
        assertThat(res.id()).isEqualTo("verif-mgr");
    }

    @Test
    void reviewDecision_approve_pageAlreadyVerifiedForAnotherPlace_marksConflictAndThrows409() {
        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));
        Fanpage page = createPage("page-1", "owner-1");
        page.setVerified(true);
        page.setOfficialPlaceId("place-old");

        FanpagePlaceVerification verification = FanpagePlaceVerification.builder()
                .id("verif-other")
                .fanpageId("page-1")
                .placeId("place-new")
                .applicantId("owner-1")
                .status(VerificationStatus.PENDING)
                .build();

        when(verificationRepository.findById("verif-other")).thenReturn(Optional.of(verification));
        when(verificationRepository.findStatusById("verif-other")).thenReturn(Optional.of(VerificationStatus.PENDING));
        when(placeClient.getPlace("place-new")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-new", "New Place", "cafe", "ACTIVE")));
        when(verificationRepository.existsByPlaceIdAndStatusAndIdNot("place-new", VerificationStatus.APPROVED, "verif-other"))
                .thenReturn(false);
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(verificationRepository.save(any(FanpagePlaceVerification.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> verificationService.reviewDecision("verif-other", new VerificationDecisionRequest("APPROVE", null)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already verified");

        assertThat(verification.getStatus()).isEqualTo(VerificationStatus.CONFLICT);
        assertThat(page.getOfficialPlaceId()).isEqualTo("place-old");
        verify(fanpageRepository, never()).save(any());
        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    void getOfficialFanpageForPlace_rejectsStaleVerificationPointingToDifferentPlace() {
        Fanpage page = createPage("page-1", "owner-1");
        page.setVerified(true);
        page.setOfficialPlaceId("place-current");

        FanpagePlaceVerification staleApproved = FanpagePlaceVerification.builder()
                .id("verif-stale").fanpageId("page-1").placeId("place-old").status(VerificationStatus.APPROVED).build();
        when(verificationRepository.findByPlaceIdAndStatus("place-old", VerificationStatus.APPROVED))
                .thenReturn(Optional.of(staleApproved));
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));

        assertThat(verificationService.getOfficialFanpageForPlace("place-old")).isEmpty();

        FanpagePlaceVerification matchingApproved = FanpagePlaceVerification.builder()
                .id("verif-current").fanpageId("page-1").placeId("place-current").status(VerificationStatus.APPROVED).build();
        when(verificationRepository.findByPlaceIdAndStatus("place-current", VerificationStatus.APPROVED))
                .thenReturn(Optional.of(matchingApproved));

        assertThat(verificationService.getOfficialFanpageForPlace("place-current")).contains(page);
    }
}
