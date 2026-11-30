package com.socialapp.fanpage.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.PageEvent;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.moderation.ProfanityFilter;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.fanpage.client.FanpageMediaClient;
import com.socialapp.fanpage.dto.AmenityDefinitionResponse;
import com.socialapp.fanpage.dto.FanpageCatalogItemResponse;
import com.socialapp.fanpage.dto.FanpagePlaceProfileResponse;
import com.socialapp.fanpage.dto.FanpageProfileImageResponse;
import com.socialapp.fanpage.dto.PlaceAmenitiesResponse;
import com.socialapp.fanpage.dto.PlacesByAmenitiesResponse;
import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.AmenityDefinition;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.FanpageDeclaredAmenity;
import com.socialapp.fanpage.entity.FanpageSelfDeclaredProfile;
import com.socialapp.fanpage.exception.FanpageProfileException;
import com.socialapp.fanpage.repository.AmenityDefinitionRepository;
import com.socialapp.fanpage.repository.FanpageDeclaredAmenityRepository;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.FanpageSelfDeclaredProfileRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import feign.FeignException;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * SE214-42 (SRS BR-18, BR-28): Manages Official Fanpage self-declared branch information
 * (openingHours, gallery/menu/catalog images, menu/catalog items, and normalized amenities)
 * completely separated from canonical Place metadata and community review ratings/attributes.
 */
@Service
public class FanpagePlaceProfileService {

    private static final Logger log = LoggerFactory.getLogger(FanpagePlaceProfileService.class);

    public static final String DATA_SOURCE = "FANPAGE_SELF_DECLARED";

    public static final List<AmenityDefinition> CANONICAL_AMENITIES = List.of(
            new AmenityDefinition("wifi", "Wi-Fi miễn phí", 1),
            new AmenityDefinition("parking", "Chỗ đỗ xe", 2),
            new AmenityDefinition("air-conditioning", "Máy lạnh", 3),
            new AmenityDefinition("power-outlets", "Ổ cắm điện", 4),
            new AmenityDefinition("outdoor-seating", "Chỗ ngồi ngoài trời", 5),
            new AmenityDefinition("card-payment", "Thanh toán thẻ / QR", 6),
            new AmenityDefinition("delivery", "Giao hàng", 7),
            new AmenityDefinition("takeaway", "Mang đi", 8),
            new AmenityDefinition("fitting-room", "Phòng thử đồ", 9),
            new AmenityDefinition("pet-friendly", "Thân thiện thú cưng", 10)
    );

    private static final Set<String> ALLOWED_FIELDS = Set.of(
            "openingHours",
            "galleryImageIds",
            "menuImageIds",
            "catalogImageIds",
            "menuItems",
            "catalogItems",
            "amenityIds"
    );

    private static final Set<String> FORBIDDEN_CANONICAL_FIELDS = Set.of(
            "name",
            "placeName",
            "address",
            "location",
            "latitude",
            "longitude",
            "primaryCategoryId",
            "secondaryCategoryIds",
            "businessStatus",
            "recordStatus",
            "rating",
            "nReview",
            "attributes",
            "placeAttributes",
            "reviews",
            "authorScore",
            "communityRating",
            "ownerId",
            "placeId",
            "officialPlaceId",
            "officialVerified",
            "verified"
    );

    private static final Set<String> OPENING_HOUR_KEYS = Set.of(
            "mon", "tue", "wed", "thu", "fri", "sat", "sun", "note"
    );

    private static final Set<String> ITEM_FIELDS = Set.of(
            "name", "price", "currency", "description", "mediaId"
    );

    private static final Set<String> IMAGE_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp"
    );

    private static final int MAX_IMAGES_PER_SECTION = 20;
    private static final int MAX_ITEMS_PER_SECTION = 100;
    private static final int MAX_AMENITIES = 20;

    private final FanpageRepository fanpageRepository;
    private final PageAdminRepository pageAdminRepository;
    private final AmenityDefinitionRepository amenityRepository;
    private final FanpageSelfDeclaredProfileRepository profileRepository;
    private final FanpageDeclaredAmenityRepository declaredAmenityRepository;
    private final FanpageMediaClient mediaClient;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public FanpagePlaceProfileService(
            FanpageRepository fanpageRepository,
            PageAdminRepository pageAdminRepository,
            AmenityDefinitionRepository amenityRepository,
            FanpageSelfDeclaredProfileRepository profileRepository,
            FanpageDeclaredAmenityRepository declaredAmenityRepository,
            FanpageMediaClient mediaClient,
            KafkaTemplate<String, Object> kafkaTemplate,
            PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper) {
        this(fanpageRepository, pageAdminRepository, amenityRepository, profileRepository,
                declaredAmenityRepository, mediaClient, kafkaTemplate, transactionManager,
                objectMapper, Clock.systemUTC());
    }

    public FanpagePlaceProfileService(
            FanpageRepository fanpageRepository,
            PageAdminRepository pageAdminRepository,
            AmenityDefinitionRepository amenityRepository,
            FanpageSelfDeclaredProfileRepository profileRepository,
            FanpageDeclaredAmenityRepository declaredAmenityRepository,
            FanpageMediaClient mediaClient,
            KafkaTemplate<String, Object> kafkaTemplate,
            PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper,
            Clock clock) {
        this.fanpageRepository = fanpageRepository;
        this.pageAdminRepository = pageAdminRepository;
        this.amenityRepository = amenityRepository;
        this.profileRepository = profileRepository;
        this.declaredAmenityRepository = declaredAmenityRepository;
        this.mediaClient = mediaClient;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionManager = transactionManager;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @PostConstruct
    public void ensureAmenitiesSeeded() {
        try {
            executeInTransaction(() -> {
                Set<String> existingIds = amenityRepository.findAll().stream()
                        .map(AmenityDefinition::getId)
                        .collect(Collectors.toSet());
                for (AmenityDefinition seed : CANONICAL_AMENITIES) {
                    if (!existingIds.contains(seed.getId())) {
                        amenityRepository.save(new AmenityDefinition(seed.getId(), seed.getName(), seed.getDisplayOrder()));
                    }
                }
                return null;
            });
        } catch (RuntimeException ignored) {
            // Tests without an active schema at bean init time call listAmenityDefinitions / seed on demand.
        }
    }

    public FanpagePlaceProfileResponse updateProfile(String fanpageId, String rawBody) {
        String actor = requireAuthenticatedUserId();
        Fanpage fanpage = fanpageRepository.findById(fanpageId)
                .orElseThrow(() -> new FanpageProfileException(
                        HttpStatus.NOT_FOUND, "FANPAGE_NOT_FOUND", "Fanpage not found: " + fanpageId));

        requirePageManager(fanpageId, actor);

        if (!fanpage.isVerified() || blank(fanpage.getOfficialPlaceId())) {
            throw new FanpageProfileException(
                    HttpStatus.FORBIDDEN, "FANPAGE_NOT_VERIFIED",
                    "Only a verified Official Fanpage for a branch Place may update self-declared profile information");
        }

        if (rawBody == null || rawBody.isBlank()) {
            throw new FanpageProfileException(
                    HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request JSON body is required");
        }
        final JsonNode body;
        try {
            body = objectMapper.readTree(rawBody);
        } catch (JsonProcessingException ex) {
            throw new FanpageProfileException(
                    HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Invalid JSON body");
        }

        return updateProfileAuthorized(fanpageId, actor, body);
    }

    private FanpagePlaceProfileResponse updateProfileAuthorized(String fanpageId, String actor, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new FanpageProfileException(
                    HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Profile update payload must be a JSON object");
        }

        List<String> forbiddenFields = new ArrayList<>();
        List<String> unknownFields = new ArrayList<>();
        body.fieldNames().forEachRemaining(field -> {
            if (FORBIDDEN_CANONICAL_FIELDS.contains(field)) {
                forbiddenFields.add(field);
            } else if (!ALLOWED_FIELDS.contains(field)) {
                unknownFields.add(field);
            }
        });

        if (!forbiddenFields.isEmpty()) {
            Collections.sort(forbiddenFields);
            throw new FanpageProfileException(
                    HttpStatus.FORBIDDEN,
                    "CANONICAL_PLACE_FIELD_FORBIDDEN",
                    "Cannot directly modify canonical Place fields or community ratings via Fanpage self-declared profile; canonical name/address/coordinates require Admin review",
                    Map.of("forbiddenFields", forbiddenFields));
        }

        if (!unknownFields.isEmpty()) {
            Collections.sort(unknownFields);
            throw new FanpageProfileException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REQUEST",
                    "Unsupported field in self-declared profile: " + String.join(", ", unknownFields));
        }

        Map<String, String> openingHours = parseOpeningHours(body.get("openingHours"));
        List<String> amenityIds = parseAndValidateAmenityIds(body.get("amenityIds"));

        Map<String, String> existingVerifiedMedia = loadExistingMediaUrls(fanpageId);

        List<FanpageProfileImageResponse> galleryImages = parseAndVerifyImageIds(
                body.get("galleryImageIds"), "galleryImageIds", actor, existingVerifiedMedia);
        List<FanpageProfileImageResponse> menuImages = parseAndVerifyImageIds(
                body.get("menuImageIds"), "menuImageIds", actor, existingVerifiedMedia);
        List<FanpageProfileImageResponse> catalogImages = parseAndVerifyImageIds(
                body.get("catalogImageIds"), "catalogImageIds", actor, existingVerifiedMedia);

        List<FanpageCatalogItemResponse> menuItems = parseAndVerifyItems(
                body.get("menuItems"), "menuItems", actor, existingVerifiedMedia);
        List<FanpageCatalogItemResponse> catalogItems = parseAndVerifyItems(
                body.get("catalogItems"), "catalogItems", actor, existingVerifiedMedia);

        Instant now = clock.instant();
        FanpagePlaceProfileResponse saved = executeInTransaction(() -> {
            Fanpage lockedPage = fanpageRepository.findById(fanpageId)
                    .orElseThrow(() -> new FanpageProfileException(
                            HttpStatus.NOT_FOUND, "FANPAGE_NOT_FOUND", "Fanpage not found: " + fanpageId));
            requirePageManager(fanpageId, actor);
            if (!lockedPage.isVerified() || blank(lockedPage.getOfficialPlaceId())) {
                throw new FanpageProfileException(
                        HttpStatus.FORBIDDEN, "FANPAGE_NOT_VERIFIED",
                        "Only a verified Official Fanpage for a branch Place may update self-declared profile information");
            }
            String placeId = lockedPage.getOfficialPlaceId();

            profileRepository.deleteByPlaceIdAndFanpageIdNot(placeId, fanpageId);
            profileRepository.flush();

            FanpageSelfDeclaredProfile profile = profileRepository.findById(fanpageId)
                    .orElseGet(() -> FanpageSelfDeclaredProfile.builder()
                            .fanpageId(fanpageId)
                            .createdAt(now)
                            .build());
            profile.setPlaceId(placeId);
            profile.setOpeningHoursJson(toJson(openingHours));
            profile.setGalleryImagesJson(toJson(galleryImages));
            profile.setMenuImagesJson(toJson(menuImages));
            profile.setCatalogImagesJson(toJson(catalogImages));
            profile.setMenuItemsJson(toJson(menuItems));
            profile.setCatalogItemsJson(toJson(catalogItems));
            profile.setUpdatedBy(actor);
            profile.setUpdatedAt(now);
            profileRepository.save(profile);

            declaredAmenityRepository.deleteByFanpageId(fanpageId);
            declaredAmenityRepository.flush();
            for (String amenityId : amenityIds) {
                declaredAmenityRepository.save(FanpageDeclaredAmenity.builder()
                        .fanpageId(fanpageId)
                        .placeId(placeId)
                        .amenityId(amenityId)
                        .build());
            }

            List<AmenityDefinitionResponse> amenityDtos = resolveAmenities(amenityIds);
            return new FanpagePlaceProfileResponse(
                    lockedPage.getId(),
                    lockedPage.getName(),
                    placeId,
                    true,
                    DATA_SOURCE,
                    openingHours,
                    galleryImages,
                    menuImages,
                    catalogImages,
                    menuItems,
                    catalogItems,
                    amenityDtos,
                    amenityDtos.stream().map(AmenityDefinitionResponse::id).toList(),
                    now
            );
        });

        if (kafkaTemplate != null) {
            try {
                var future = kafkaTemplate.send(KafkaTopics.PAGE, new PageEvent(fanpageId, actor, "PROFILE_UPDATED", now));
                if (future != null) {
                    future.whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.warn("Failed to publish PROFILE_UPDATED event for fanpage {}", fanpageId, ex);
                        }
                    });
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to publish PROFILE_UPDATED event for fanpage {}", fanpageId, ex);
            }
        }
        return saved;
    }

    @Transactional(readOnly = true)
    public FanpagePlaceProfileResponse getProfileByFanpageId(String fanpageId) {
        Fanpage fanpage = fanpageRepository.findById(fanpageId)
                .orElseThrow(() -> new FanpageProfileException(
                        HttpStatus.NOT_FOUND, "FANPAGE_NOT_FOUND", "Fanpage not found: " + fanpageId));
        if (!fanpage.isVerified() || blank(fanpage.getOfficialPlaceId())) {
            throw new FanpageProfileException(
                    HttpStatus.NOT_FOUND, "FANPAGE_PROFILE_NOT_FOUND",
                    "Fanpage is not verified as an Official Fanpage for any Place");
        }
        return buildProfileResponse(fanpage);
    }

    @Transactional(readOnly = true)
    public FanpagePlaceProfileResponse getProfileByPlaceId(String placeId) {
        if (blank(placeId)) {
            throw new FanpageProfileException(
                    HttpStatus.NOT_FOUND, "FANPAGE_PROFILE_NOT_FOUND", "Official Fanpage profile not found for this Place");
        }
        Fanpage fanpage = fanpageRepository.findByOfficialPlaceIdAndVerifiedTrue(placeId.trim())
                .orElseThrow(() -> new FanpageProfileException(
                        HttpStatus.NOT_FOUND, "FANPAGE_PROFILE_NOT_FOUND",
                        "Place does not have a verified Official Fanpage"));
        return buildProfileResponse(fanpage);
    }

    @Transactional(readOnly = true)
    public List<AmenityDefinitionResponse> listAmenityDefinitions() {
        List<AmenityDefinition> stored = amenityRepository.findAllByOrderByDisplayOrderAscIdAsc();
        if (stored.isEmpty()) {
            return CANONICAL_AMENITIES.stream()
                    .map(a -> new AmenityDefinitionResponse(a.getId(), a.getName()))
                    .toList();
        }
        return stored.stream()
                .map(a -> new AmenityDefinitionResponse(a.getId(), a.getName()))
                .toList();
    }

    /**
     * Internal read for SE214-36 (BR-28): returns the normalized self-declared amenityIds
     * published by the verified Official Fanpage of {@code placeId}.
     */
    @Transactional(readOnly = true)
    public PlaceAmenitiesResponse getPlaceAmenities(String placeId) {
        if (blank(placeId)) {
            return new PlaceAmenitiesResponse(placeId, null, List.of());
        }
        String normalizedPlaceId = placeId.trim();
        var official = fanpageRepository.findByOfficialPlaceIdAndVerifiedTrue(normalizedPlaceId);
        if (official.isEmpty()) {
            return new PlaceAmenitiesResponse(normalizedPlaceId, null, List.of());
        }
        String fanpageId = official.get().getId();
        List<String> ids = loadDeclaredAmenities(fanpageId).stream()
                .map(AmenityDefinitionResponse::id)
                .toList();
        return new PlaceAmenitiesResponse(normalizedPlaceId, fanpageId, ids);
    }

    /**
     * Internal intersection query for SE214-36 (BR-28): returns every placeId whose verified
     * Official Fanpage has self-declared ALL requested {@code amenityIds}.
     */
    @Transactional(readOnly = true)
    public PlacesByAmenitiesResponse findPlaceIdsByAmenities(List<String> rawAmenityIds) {
        if (rawAmenityIds == null || rawAmenityIds.isEmpty()) {
            return new PlacesByAmenitiesResponse(List.of(), List.of());
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String raw : rawAmenityIds) {
            if (raw != null && !raw.isBlank()) {
                for (String token : raw.split(",")) {
                    if (!token.isBlank()) {
                        normalized.add(token.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        if (normalized.isEmpty()) {
            return new PlacesByAmenitiesResponse(List.of(), List.of());
        }
        if (normalized.size() > MAX_AMENITIES) {
            throw new BadRequestException("Too many amenityIds (max " + MAX_AMENITIES + ")");
        }
        Set<String> validIds = allAmenityCatalog().keySet();
        List<String> invalid = normalized.stream().filter(id -> !validIds.contains(id)).toList();
        if (!invalid.isEmpty()) {
            throw new BadRequestException("Unsupported amenity IDs: " + String.join(", ", invalid));
        }
        List<String> amenityList = new ArrayList<>(normalized);
        List<String> placeIds = declaredAmenityRepository.findPlaceIdsHavingAllAmenities(
                amenityList, amenityList.size());
        return new PlacesByAmenitiesResponse(amenityList, placeIds);
    }

    private FanpagePlaceProfileResponse buildProfileResponse(Fanpage fanpage) {
        var rowOpt = profileRepository.findById(fanpage.getId());
        if (rowOpt.isEmpty()) {
            return new FanpagePlaceProfileResponse(
                    fanpage.getId(),
                    fanpage.getName(),
                    fanpage.getOfficialPlaceId(),
                    true,
                    DATA_SOURCE,
                    Map.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    null
            );
        }

        FanpageSelfDeclaredProfile row = rowOpt.get();
        Map<String, String> openingHours = fromJson(row.getOpeningHoursJson(), new TypeReference<>() {}, Map.of());
        List<FanpageProfileImageResponse> galleryImages = fromJson(row.getGalleryImagesJson(), new TypeReference<>() {}, List.of());
        List<FanpageProfileImageResponse> menuImages = fromJson(row.getMenuImagesJson(), new TypeReference<>() {}, List.of());
        List<FanpageProfileImageResponse> catalogImages = fromJson(row.getCatalogImagesJson(), new TypeReference<>() {}, List.of());
        List<FanpageCatalogItemResponse> menuItems = fromJson(row.getMenuItemsJson(), new TypeReference<>() {}, List.of());
        List<FanpageCatalogItemResponse> catalogItems = fromJson(row.getCatalogItemsJson(), new TypeReference<>() {}, List.of());
        List<AmenityDefinitionResponse> amenities = loadDeclaredAmenities(fanpage.getId());

        return new FanpagePlaceProfileResponse(
                fanpage.getId(),
                fanpage.getName(),
                fanpage.getOfficialPlaceId(),
                true,
                DATA_SOURCE,
                openingHours,
                galleryImages,
                menuImages,
                catalogImages,
                menuItems,
                catalogItems,
                amenities,
                amenities.stream().map(AmenityDefinitionResponse::id).toList(),
                row.getUpdatedAt()
        );
    }

    private List<AmenityDefinitionResponse> loadDeclaredAmenities(String fanpageId) {
        List<String> ids = declaredAmenityRepository.findByFanpageId(fanpageId).stream()
                .map(FanpageDeclaredAmenity::getAmenityId)
                .toList();
        return resolveAmenities(ids);
    }

    private List<AmenityDefinitionResponse> resolveAmenities(List<String> amenityIds) {
        if (amenityIds == null || amenityIds.isEmpty()) {
            return List.of();
        }
        Map<String, AmenityDefinition> catalog = allAmenityCatalog();
        return amenityIds.stream()
                .map(catalog::get)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(AmenityDefinition::getDisplayOrder).thenComparing(AmenityDefinition::getId))
                .map(a -> new AmenityDefinitionResponse(a.getId(), a.getName()))
                .toList();
    }

    private Map<String, AmenityDefinition> allAmenityCatalog() {
        List<AmenityDefinition> stored = amenityRepository.findAllByOrderByDisplayOrderAscIdAsc();
        List<AmenityDefinition> source = stored.isEmpty() ? CANONICAL_AMENITIES : stored;
        Map<String, AmenityDefinition> map = new LinkedHashMap<>();
        for (AmenityDefinition item : source) {
            map.put(item.getId(), item);
        }
        return map;
    }

    private Map<String, String> loadExistingMediaUrls(String fanpageId) {
        var rowOpt = profileRepository.findById(fanpageId);
        if (rowOpt.isEmpty()) {
            return Map.of();
        }
        FanpageSelfDeclaredProfile row = rowOpt.get();
        Map<String, String> existing = new HashMap<>();
        for (String json : List.of(row.getGalleryImagesJson(), row.getMenuImagesJson(), row.getCatalogImagesJson())) {
            List<FanpageProfileImageResponse> imgs = fromJson(json, new TypeReference<>() {}, List.of());
            for (var img : imgs) {
                if (img.mediaId() != null && img.url() != null) {
                    existing.put(img.mediaId(), img.url());
                }
            }
        }
        for (String json : List.of(row.getMenuItemsJson(), row.getCatalogItemsJson())) {
            List<FanpageCatalogItemResponse> items = fromJson(json, new TypeReference<>() {}, List.of());
            for (var item : items) {
                if (item.mediaId() != null && item.imageUrl() != null) {
                    existing.put(item.mediaId(), item.imageUrl());
                }
            }
        }
        return existing;
    }

    private Map<String, String> parseOpeningHours(JsonNode node) {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                    "openingHours must be a JSON object keyed by mon..sun or note");
        }
        Map<String, String> result = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> {
            String key = entry.getKey() == null ? "" : entry.getKey().trim().toLowerCase(Locale.ROOT);
            if (!OPENING_HOUR_KEYS.contains(key)) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                        "Invalid openingHours key: " + entry.getKey());
            }
            JsonNode value = entry.getValue();
            if (value == null || value.isNull()) {
                return;
            }
            if (!value.isTextual()) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                        "openingHours value for '" + key + "' must be a string");
            }
            String text = value.asText().trim();
            if (text.isEmpty()) {
                return;
            }
            if (text.length() > 120) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                        "openingHours value for '" + key + "' must not exceed 120 characters");
            }
            if (ProfanityFilter.containsProfanity(text)) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                        "openingHours content violates community guidelines");
            }
            result.put(key, text);
        });
        return result;
    }

    private List<String> parseAndValidateAmenityIds(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                    "amenityIds must be an array of amenity IDs");
        }
        LinkedHashSet<String> requested = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (!item.isTextual() || item.asText().isBlank()) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_AMENITY",
                        "Amenity ID must not be blank");
            }
            requested.add(item.asText().trim().toLowerCase(Locale.ROOT));
        }
        if (requested.size() > MAX_AMENITIES) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_AMENITY",
                    "Cannot exceed " + MAX_AMENITIES + " amenities");
        }
        if (requested.isEmpty()) {
            return List.of();
        }
        Set<String> validIds = allAmenityCatalog().keySet();
        List<String> invalid = requested.stream().filter(id -> !validIds.contains(id)).toList();
        if (!invalid.isEmpty()) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_AMENITY",
                    "Unsupported amenity IDs: " + String.join(", ", invalid),
                    Map.of("invalidAmenityIds", invalid));
        }
        return new ArrayList<>(requested);
    }

    private List<FanpageProfileImageResponse> parseAndVerifyImageIds(
            JsonNode node,
            String fieldName,
            String actor,
            Map<String, String> existingVerifiedMedia) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                    fieldName + " must be an array of media IDs");
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (!item.isTextual() || item.asText().isBlank()) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA",
                        "Media ID in " + fieldName + " must not be blank");
            }
            ids.add(item.asText().trim());
        }
        if (ids.size() > MAX_IMAGES_PER_SECTION) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA",
                    fieldName + " must not exceed " + MAX_IMAGES_PER_SECTION + " images");
        }
        List<FanpageProfileImageResponse> verified = new ArrayList<>(ids.size());
        for (String mediaId : ids) {
            verified.add(resolveVerifiedImage(mediaId, actor, existingVerifiedMedia));
        }
        return verified;
    }

    private List<FanpageCatalogItemResponse> parseAndVerifyItems(
            JsonNode node,
            String fieldName,
            String actor,
            Map<String, String> existingVerifiedMedia) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                    fieldName + " must be an array of items");
        }
        if (node.size() > MAX_ITEMS_PER_SECTION) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                    fieldName + " must not exceed " + MAX_ITEMS_PER_SECTION + " items");
        }
        List<FanpageCatalogItemResponse> items = new ArrayList<>(node.size());
        for (JsonNode elem : node) {
            if (!elem.isObject()) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                        "Each entry in " + fieldName + " must be a JSON object");
            }
            elem.fieldNames().forEachRemaining(k -> {
                if (!ITEM_FIELDS.contains(k)) {
                    throw new FanpageProfileException(
                            HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                            "Unsupported field in " + fieldName + ": " + k);
                }
            });
            JsonNode nameNode = elem.get("name");
            if (nameNode == null || !nameNode.isTextual() || nameNode.asText().isBlank()) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                        "Item name in " + fieldName + " is required");
            }
            String name = nameNode.asText().trim();
            if (name.length() > 120 || ProfanityFilter.containsProfanity(name)) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                        "Item name in " + fieldName + " is invalid or exceeds 120 characters");
            }

            Double price = null;
            JsonNode priceNode = elem.get("price");
            if (priceNode != null && !priceNode.isNull()) {
                if (!priceNode.isNumber() || !Double.isFinite(priceNode.doubleValue()) || priceNode.doubleValue() < 0) {
                    throw new FanpageProfileException(
                            HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                            "Item price in " + fieldName + " must be a non-negative number");
                }
                price = priceNode.doubleValue();
            }

            String currency = null;
            JsonNode currencyNode = elem.get("currency");
            if (currencyNode != null && !currencyNode.isNull()) {
                if (!currencyNode.isTextual() || currencyNode.asText().trim().length() > 10) {
                    throw new FanpageProfileException(
                            HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                            "Invalid currency code");
                }
                currency = currencyNode.asText().trim().toUpperCase(Locale.ROOT);
            } else if (price != null) {
                currency = "VND";
            }

            String description = null;
            JsonNode descNode = elem.get("description");
            if (descNode != null && !descNode.isNull()) {
                if (!descNode.isTextual()) {
                    throw new FanpageProfileException(
                            HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                            "Item description must be a string");
                }
                String trimmed = descNode.asText().trim();
                if (trimmed.length() > 500 || ProfanityFilter.containsProfanity(trimmed)) {
                    throw new FanpageProfileException(
                            HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR",
                            "Item description is invalid or exceeds 500 characters");
                }
                description = trimmed.isEmpty() ? null : trimmed;
            }

            String mediaId = null;
            String imageUrl = null;
            JsonNode mediaIdNode = elem.get("mediaId");
            if (mediaIdNode != null && !mediaIdNode.isNull()) {
                if (!mediaIdNode.isTextual() || mediaIdNode.asText().isBlank()) {
                    throw new FanpageProfileException(
                            HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA",
                            "Invalid mediaId in " + fieldName);
                }
                FanpageProfileImageResponse img = resolveVerifiedImage(
                        mediaIdNode.asText().trim(), actor, existingVerifiedMedia);
                mediaId = img.mediaId();
                imageUrl = img.url();
            }

            items.add(new FanpageCatalogItemResponse(name, price, currency, description, mediaId, imageUrl));
        }
        return items;
    }

    private FanpageProfileImageResponse resolveVerifiedImage(
            String mediaId,
            String actor,
            Map<String, String> existingVerifiedMedia) {
        if (existingVerifiedMedia.containsKey(mediaId)) {
            return new FanpageProfileImageResponse(mediaId, existingVerifiedMedia.get(mediaId));
        }
        FanpageMediaClient.Media media;
        try {
            ApiResponse<FanpageMediaClient.Media> response = mediaClient.get(mediaId);
            media = response != null && response.success() ? response.data() : null;
        } catch (FeignException.NotFound ex) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA",
                    "Media not found: " + mediaId);
        } catch (RuntimeException ex) {
            if (hasFeignStatus(ex, 404)) {
                throw new FanpageProfileException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA",
                        "Media not found: " + mediaId);
            }
            throw new FanpageProfileException(
                    HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE",
                    "Cannot verify attached media right now, please retry");
        }
        if (media == null || !mediaId.equals(media.id())
                || !IMAGE_CONTENT_TYPES.contains(Objects.toString(media.contentType(), ""))) {
            throw new FanpageProfileException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA",
                    "Only valid JPEG, PNG, GIF or WebP images are accepted");
        }
        if (!actor.equals(media.ownerId())) {
            throw new FanpageProfileException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Cannot attach media belonging to another account");
        }
        return new FanpageProfileImageResponse(media.id(), media.url());
    }

    private void requirePageManager(String fanpageId, String userId) {
        boolean manager = pageAdminRepository.findByPageIdAndUserId(fanpageId, userId)
                .map(admin -> admin.getRole() == AdminRole.OWNER
                        || admin.getRole() == AdminRole.ADMIN
                        || admin.getRole() == AdminRole.EDITOR)
                .orElse(false);
        if (!manager) {
            throw new FanpageProfileException(
                    HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only Fanpage managers may update self-declared profile information");
        }
    }

    private String requireAuthenticatedUserId() {
        String userId = CurrentUserContext.getUserId();
        if (blank(userId)) {
            throw new FanpageProfileException(
                    HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required");
        }
        return userId.trim();
    }

    private <T> T executeInTransaction(java.util.function.Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        return new TransactionTemplate(transactionManager).execute(status -> action.get());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize Fanpage self-declared profile", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> type, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            T parsed = objectMapper.readValue(json, type);
            return parsed != null ? parsed : fallback;
        } catch (JsonProcessingException ex) {
            return fallback;
        }
    }

    private static boolean hasFeignStatus(Throwable ex, int status) {
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            if (cur instanceof FeignException fe && fe.status() == status) {
                return true;
            }
        }
        return false;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
