package com.socialapp.fanpage.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.fanpage.client.FanpageMediaClient;
import com.socialapp.fanpage.controller.AmenityController;
import com.socialapp.fanpage.controller.FanpageController;
import com.socialapp.fanpage.controller.FanpagePlaceProfileController;
import com.socialapp.fanpage.controller.FanpageProfileExceptionHandler;
import com.socialapp.fanpage.controller.InternalFanpageAmenitiesController;
import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.FanpageDeclaredAmenity;
import com.socialapp.fanpage.entity.FanpageSelfDeclaredProfile;
import com.socialapp.fanpage.entity.PageAdmin;
import com.socialapp.fanpage.repository.AmenityDefinitionRepository;
import com.socialapp.fanpage.repository.FanpageDeclaredAmenityRepository;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.FanpageSelfDeclaredProfileRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import com.socialapp.fanpage.repository.PageFollowerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FanpagePlaceProfileServiceTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final Map<String, Fanpage> pages = new LinkedHashMap<>();
    private final Map<String, FanpageSelfDeclaredProfile> profiles = new LinkedHashMap<>();
    private final List<FanpageDeclaredAmenity> declaredAmenities = new ArrayList<>();

    private FanpageRepository fanpageRepo;
    private PageAdminRepository adminRepo;
    private AmenityDefinitionRepository amenityRepo;
    private FanpageSelfDeclaredProfileRepository profileRepo;
    private FanpageDeclaredAmenityRepository declaredAmenityRepo;
    private FanpageMediaClient mediaClient;
    private MockMvc mvc;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        fanpageRepo = mock(FanpageRepository.class);
        adminRepo = mock(PageAdminRepository.class);
        amenityRepo = mock(AmenityDefinitionRepository.class);
        profileRepo = mock(FanpageSelfDeclaredProfileRepository.class);
        declaredAmenityRepo = mock(FanpageDeclaredAmenityRepository.class);
        mediaClient = mock(FanpageMediaClient.class);
        KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);

        when(amenityRepo.findAllByOrderByDisplayOrderAscIdAsc())
                .thenReturn(FanpagePlaceProfileService.CANONICAL_AMENITIES);
        when(fanpageRepo.findById(anyString())).thenAnswer(inv -> Optional.ofNullable(pages.get(inv.getArgument(0))));
        when(fanpageRepo.findByOfficialPlaceIdAndVerifiedTrue(anyString())).thenAnswer(inv -> {
            String pid = inv.getArgument(0);
            return pages.values().stream()
                    .filter(p -> p.isVerified() && pid.equals(p.getOfficialPlaceId()))
                    .findFirst();
        });
        when(profileRepo.findById(anyString())).thenAnswer(inv -> Optional.ofNullable(profiles.get(inv.getArgument(0))));
        when(profileRepo.save(any(FanpageSelfDeclaredProfile.class))).thenAnswer(inv -> {
            FanpageSelfDeclaredProfile p = inv.getArgument(0);
            profiles.put(p.getFanpageId(), p);
            return p;
        });
        doAnswer(inv -> {
            String fid = inv.getArgument(0);
            declaredAmenities.removeIf(a -> fid.equals(a.getFanpageId()));
            return null;
        }).when(declaredAmenityRepo).deleteByFanpageId(anyString());
        when(declaredAmenityRepo.save(any(FanpageDeclaredAmenity.class))).thenAnswer(inv -> {
            FanpageDeclaredAmenity a = inv.getArgument(0);
            declaredAmenities.add(a);
            return a;
        });
        when(declaredAmenityRepo.findByFanpageId(anyString())).thenAnswer(inv -> {
            String fid = inv.getArgument(0);
            return declaredAmenities.stream().filter(a -> fid.equals(a.getFanpageId())).toList();
        });

        FanpageService fanpageService = new FanpageService(
                fanpageRepo, mock(PageFollowerRepository.class), adminRepo, kafka);
        FanpagePlaceProfileService profileService = new FanpagePlaceProfileService(
                fanpageRepo, adminRepo, amenityRepo, profileRepo, declaredAmenityRepo,
                mediaClient, kafka, null, mapper,
                Clock.fixed(Instant.parse("2026-11-27T01:00:00Z"), ZoneOffset.UTC));

        mvc = MockMvcBuilders.standaloneSetup(
                        new FanpageController(fanpageService, mapper),
                        new FanpagePlaceProfileController(profileService),
                        new AmenityController(profileService),
                        new InternalFanpageAmenitiesController(profileService))
                .setControllerAdvice(new FanpageProfileExceptionHandler(), new GlobalExceptionHandler())
                .build();

        pages.put("fp-a", Fanpage.builder().id("fp-a").name("Cafe Q1 Official").ownerId("mgr-a")
                .verified(true).officialPlaceId("place-a").build());
        pages.put("fp-unverified", Fanpage.builder().id("fp-unverified").name("Draft Page").ownerId("mgr-u")
                .verified(false).officialPlaceId(null).build());

        when(adminRepo.findByPageIdAndUserId("fp-a", "mgr-a"))
                .thenReturn(Optional.of(PageAdmin.builder().pageId("fp-a").userId("mgr-a").role(AdminRole.OWNER).build()));
        when(adminRepo.findByPageIdAndUserId("fp-a", "editor-a"))
                .thenReturn(Optional.of(PageAdmin.builder().pageId("fp-a").userId("editor-a").role(AdminRole.EDITOR).build()));
        when(adminRepo.findByPageIdAndUserId("fp-unverified", "mgr-u"))
                .thenReturn(Optional.of(PageAdmin.builder().pageId("fp-unverified").userId("mgr-u").role(AdminRole.OWNER).build()));

        when(mediaClient.get("img-1")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("img-1", "mgr-a", "/api/media/img-1/content/space.jpg", "image/jpeg")));
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void selfDeclaredProfileSeparatesCanonicalFieldsAndEnforcesOfficialBranchGovernance() throws Exception {
        mvc.perform(get("/api/amenities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(10))
                .andExpect(jsonPath("$.data[0].id").value("wifi"))
                .andExpect(jsonPath("$.data[3].id").value("power-outlets"));

        CurrentUserContext.setForTests("mgr-u", List.of("USER"));
        mvc.perform(put("/api/pages/fp-unverified/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\"]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FANPAGE_NOT_VERIFIED"));

        CurrentUserContext.setForTests("stranger", List.of("USER"));
        mvc.perform(put("/api/pages/fp-a/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\"]}"))
                .andExpect(status().isForbidden());

        CurrentUserContext.setForTests("mgr-a", List.of("USER"));
        for (String payload : List.of(
                "{\"name\":\"Fake Name\",\"amenityIds\":[\"wifi\"]}",
                "{\"address\":\"999 Fake St\"}",
                "{\"latitude\":10.77,\"longitude\":106.66}",
                "{\"rating\":5.0}",
                "{\"attributes\":[{\"attributeId\":\"drink-quality\",\"score\":5}]}"
        )) {
            mvc.perform(put("/api/pages/fp-a/place-profile")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CANONICAL_PLACE_FIELD_FORBIDDEN"))
                    .andExpect(jsonPath("$.details.forbiddenFields").isArray());
        }

        mvc.perform(put("/api/pages/fp-a/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\",\"unknown-amenity\"]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_AMENITY"));

        mvc.perform(put("/api/pages/fp-a/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "openingHours": {"mon": "07:00-22:00", "sun": "08:00-23:00"},
                                  "galleryImageIds": ["img-1"],
                                  "menuItems": [{"name": "Cà phê sữa đá", "price": 35000, "mediaId": "img-1"}],
                                  "amenityIds": ["wifi", "power-outlets"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fanpageId").value("fp-a"))
                .andExpect(jsonPath("$.data.placeId").value("place-a"))
                .andExpect(jsonPath("$.data.officialVerified").value(true))
                .andExpect(jsonPath("$.data.dataSource").value("FANPAGE_SELF_DECLARED"))
                .andExpect(jsonPath("$.data.openingHours.mon").value("07:00-22:00"))
                .andExpect(jsonPath("$.data.galleryImages[0].mediaId").value("img-1"))
                .andExpect(jsonPath("$.data.menuItems[0].currency").value("VND"))
                .andExpect(jsonPath("$.data.amenityIds[0]").value("wifi"))
                .andExpect(jsonPath("$.data.amenityIds[1]").value("power-outlets"));

        // Editor re-saves while preserving verified image uploaded by mgr-a
        CurrentUserContext.setForTests("editor-a", List.of("USER"));
        mvc.perform(put("/api/pages/fp-a/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "openingHours": {"mon": "06:30-22:30"},
                                  "galleryImageIds": ["img-1"],
                                  "amenityIds": ["wifi"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.openingHours.mon").value("06:30-22:30"))
                .andExpect(jsonPath("$.data.galleryImages[0].mediaId").value("img-1"));

        // Guest reads profile by pageId and placeId
        CurrentUserContext.clearForTests();
        mvc.perform(get("/api/pages/fp-a/place-profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.placeId").value("place-a"));
        mvc.perform(get("/api/places/place-a/fanpage-profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fanpageId").value("fp-a"));
        mvc.perform(get("/api/places/missing-place/fanpage-profile"))
                .andExpect(status().isNotFound());

        // Non-platform admin blocked on owner-transfer even with malformed JSON
        CurrentUserContext.setForTests("mgr-a", List.of("USER"));
        mvc.perform(post("/api/pages/fp-a/owner-transfer")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PERMISSION_DENIED"));
    }

    @Test
    void internalPlacesByAmenitiesRejectsUnknownAndOversizedAmenityIds() throws Exception {
        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", "wifi,unknown-amenity"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        String twentyOne = java.util.stream.IntStream.rangeClosed(1, 21)
                .mapToObj(i -> "amenity-" + i)
                .collect(java.util.stream.Collectors.joining(","));
        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", twentyOne))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }
}
