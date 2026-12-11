package com.socialapp.post.service;

import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAmenitiesClient;
import com.socialapp.post.dto.AreaResponse;
import com.socialapp.post.dto.PlaceAttributesResponse;
import com.socialapp.post.dto.PlacePriceLevel;
import com.socialapp.post.dto.OutingVenueFacts;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.dto.PlacePatchRequest;
import com.socialapp.post.repository.PlaceReadRepository;
import feign.FeignException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

@Service
public class PlaceQueryService {
    private static final int MAX_FILTER_IDS = 20;

    private final PlaceReadRepository places;
    private final FanpageAmenitiesClient fanpageAmenities;

    @Autowired
    public PlaceQueryService(PlaceReadRepository places, FanpageAmenitiesClient fanpageAmenities) {
        this.places = places;
        this.fanpageAmenities = fanpageAmenities;
    }

    public PlaceQueryService(PlaceReadRepository places) {
        this(places, null);
    }

    public List<AreaResponse> listAreas() {
        return places.findAllAreas();
    }

    public PlaceResponse getPlace(String id) {
        return places.findVisibleById(id).orElseThrow(() -> new ResourceNotFoundException("Place not found"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PlaceAttributesResponse attributes(String id, boolean expanded) {
        getPlace(id);
        return places.attributes(id, expanded);
    }

    public PageResponse<PlaceResponse> search(String query, String categoryId, int page, int size) {
        return search(query, categoryId, null, List.of(), List.of(), List.of(), List.of(), page, size);
    }

    public PageResponse<PlaceResponse> search(String query, String categoryId, Double minRating, int page, int size) {
        return search(query, categoryId, minRating, List.of(), List.of(), List.of(), List.of(), page, size);
    }

    public PageResponse<PlaceResponse> search(
            String query,
            String categoryId,
            Double minRating,
            List<String> attributeIds,
            List<String> amenityIds,
            int page,
            int size) {
        return search(query, categoryId, minRating, attributeIds, amenityIds, List.of(), List.of(), page, size);
    }

    public PageResponse<PlaceResponse> search(
            String query,
            String categoryId,
            Double minRating,
            List<String> attributeIds,
            List<String> amenityIds,
            List<String> priceLevels,
            List<String> areaIds,
            int page,
            int size) {
        if (page < 0 || size < 1 || size > 100 || (query != null && query.codePointCount(0, query.length()) > 200)) {
            throw new BadRequestException("Invalid Place search parameters");
        }
        if (categoryId != null && (categoryId.isBlank() || categoryId.length() > 255)) {
            throw new BadRequestException("Invalid category ID");
        }
        if (minRating != null && (!Double.isFinite(minRating) || minRating < 1.0 || minRating > 5.0)) {
            throw new BadRequestException("Invalid minRating");
        }
        List<String> normalizedKeywords = keywords(query);
        List<String> normalizedAttributes = normalizeFilterIds(
                attributeIds, "attributeIds", UnaryOperator.identity(), false);
        List<String> normalizedAmenities = normalizeFilterIds(
                amenityIds, "amenityIds", token -> token.toLowerCase(Locale.ROOT), false);
        List<String> normalizedPriceLevels = normalizeFilterIds(
                priceLevels, "priceLevels", token -> PlacePriceLevel.parse(token).name(), true);
        List<String> normalizedAreaIds = normalizeFilterIds(
                areaIds, "areaIds", token -> token.toLowerCase(Locale.ROOT), true);

        if (!normalizedAttributes.isEmpty()) {
            Set<String> existing = places.findExistingAttributeIds(normalizedAttributes);
            for (String attrId : normalizedAttributes) {
                if (!existing.contains(attrId)) {
                    throw new BadRequestException("Unknown attribute ID: " + attrId);
                }
            }
        }

        if (!normalizedAreaIds.isEmpty()) {
            Set<String> existingAreas = places.findExistingAreaIds(normalizedAreaIds);
            for (String areaId : normalizedAreaIds) {
                if (!existingAreas.contains(areaId)) {
                    throw new BadRequestException("Unknown area ID: " + areaId);
                }
            }
        }

        List<String> allowedPlaceIds = null;
        if (!normalizedAmenities.isEmpty()) {
            allowedPlaceIds = resolvePlaceIdsForAmenities(normalizedAmenities);
            if (allowedPlaceIds.isEmpty()) {
                return new PageResponse<>(List.of(), page, size, 0L, 0, true);
            }
        }

        var pageRequest = PageRequest.of(page, size);
        if (normalizedAttributes.isEmpty()
                && allowedPlaceIds == null
                && normalizedPriceLevels.isEmpty()
                && normalizedAreaIds.isEmpty()) {
            var result = minRating == null
                    ? places.searchVisible(normalizedKeywords, categoryId, pageRequest)
                    : places.searchVisible(normalizedKeywords, categoryId, minRating, pageRequest);
            return PageResponse.from(result);
        }
        if (normalizedPriceLevels.isEmpty() && normalizedAreaIds.isEmpty()) {
            return PageResponse.from(places.searchVisible(
                    normalizedKeywords, categoryId, minRating, normalizedAttributes, allowedPlaceIds, pageRequest));
        }
        return PageResponse.from(places.searchVisible(
                normalizedKeywords,
                categoryId,
                minRating,
                normalizedAttributes,
                allowedPlaceIds,
                normalizedPriceLevels,
                normalizedAreaIds,
                pageRequest));
    }

    public static List<String> normalizeFilterIds(
            List<String> rawValues,
            String name,
            UnaryOperator<String> normalizer,
            boolean enforceRawTokenLimit) {
        if (rawValues == null || rawValues.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        int rawTokenCount = 0;
        for (String raw : rawValues) {
            if (raw == null || raw.isBlank()) {
                throw new BadRequestException("Invalid " + name);
            }
            for (String segment : raw.split(",", -1)) {
                String token = segment.trim();
                if (token.isEmpty() || token.length() > 255) {
                    throw new BadRequestException("Invalid " + name);
                }
                rawTokenCount++;
                if (enforceRawTokenLimit && rawTokenCount > MAX_FILTER_IDS) {
                    throw new BadRequestException("Too many " + name);
                }
                ids.add(normalizer.apply(token));
            }
        }
        if (ids.size() > MAX_FILTER_IDS) {
            throw new BadRequestException("Too many " + name);
        }
        return List.copyOf(ids);
    }

    private List<String> resolvePlaceIdsForAmenities(List<String> amenityIds) {
        if (fanpageAmenities == null) {
            throw new ServiceUnavailableException("Amenity filter service is temporarily unavailable");
        }
        FanpageAmenitiesClient.PlacesByAmenitiesResponse response;
        try {
            response = fanpageAmenities.getPlacesByAmenities(amenityIds);
        } catch (BadRequestException ex) {
            throw ex;
        } catch (FeignException.BadRequest ex) {
            throw new BadRequestException("Unsupported amenity ID");
        } catch (ServiceUnavailableException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ServiceUnavailableException("Amenity filter service is temporarily unavailable");
        }
        if (response == null) {
            throw new ServiceUnavailableException("Amenity filter service returned an empty response");
        }
        return response.placeIds() == null ? List.of() : List.copyOf(new LinkedHashSet<>(response.placeIds()));
    }

    /** Tách từ khóa theo mọi loại khoảng trắng Unicode; từ trùng chỉ giữ một lần. */
    static List<String> keywords(String query) {
        if (query == null) return List.of();
        var keywords = new LinkedHashSet<String>();
        for (String keyword : WHITESPACE.split(query.strip())) {
            if (!keyword.isEmpty()) keywords.add(keyword);
        }
        if (keywords.size() > MAX_KEYWORDS) throw new BadRequestException("Too many Place search keywords");
        return List.copyOf(keywords);
    }

    private static final int MAX_KEYWORDS = 10;
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+", Pattern.UNICODE_CHARACTER_CLASS);

    @Transactional
    public OutingVenueFacts replaceOutingFacts(String id, OutingVenueFacts facts) {
        if (!CurrentUserContext.hasAdminRole()) throw new ForbiddenException("Admin role required");
        places.replaceOutingFacts(id, facts);
        return facts;
    }

    @Transactional
    public PlaceResponse updatePlace(String id, PlacePatchRequest patch) {
        if (!CurrentUserContext.hasAdminRole()) throw new ForbiddenException("Admin role required");
        if (patch == null || (patch.name() == null && patch.primaryCategoryId() == null
                && patch.secondaryCategoryIds() == null && patch.businessStatus() == null
                && patch.location() == null && patch.priceLevel() == null && patch.areaId() == null
                && !patch.clearPriceLevel() && !patch.clearAreaId())) {
            throw new BadRequestException("At least one Place field is required");
        }
        if (patch.name() != null && (patch.name().isBlank() || patch.name().strip().length() > 255)) {
            throw new BadRequestException("Invalid Place name");
        }
        if (patch.primaryCategoryId() != null && (patch.primaryCategoryId().isBlank() || patch.primaryCategoryId().length() > 255)) {
            throw new BadRequestException("Invalid primary category");
        }
        if (patch.secondaryCategoryIds() != null && (patch.secondaryCategoryIds().size() > 50
                || patch.secondaryCategoryIds().stream().anyMatch(value -> value == null || value.isBlank() || value.length() > 255))) {
            throw new BadRequestException("Invalid secondary categories");
        }
        if (patch.businessStatus() != null && !Set.of("ACTIVE", "TEMPORARILY_CLOSED", "PERMANENTLY_CLOSED").contains(patch.businessStatus())) {
            throw new BadRequestException("Invalid business status");
        }
        if (patch.location() != null) {
            var location = patch.location();
            if (location.address() == null || location.address().isBlank() || location.address().strip().length() > 2000) {
                throw new BadRequestException("Invalid address");
            }
            boolean validCoordinates = location.latitude() != null && location.longitude() != null
                    && Double.isFinite(location.latitude()) && Double.isFinite(location.longitude())
                    && location.latitude() >= -90 && location.latitude() <= 90
                    && location.longitude() >= -180 && location.longitude() <= 180;
            if (!validCoordinates) throw new BadRequestException("Invalid coordinates");
        }
        String normalizedPriceLevel = (patch.clearPriceLevel() || patch.priceLevel() == null)
                ? null
                : PlacePriceLevel.parse(patch.priceLevel()).name();
        String normalizedAreaId = null;
        if (!patch.clearAreaId() && patch.areaId() != null) {
            normalizedAreaId = patch.areaId().trim().toLowerCase(Locale.ROOT);
            if (normalizedAreaId.isEmpty() || normalizedAreaId.length() > 255) {
                throw new BadRequestException("Invalid areaId");
            }
        }
        PlacePatchRequest normalizedPatch = (patch.priceLevel() == null && patch.areaId() == null)
                ? patch
                : new PlacePatchRequest(
                        patch.name(),
                        patch.primaryCategoryId(),
                        patch.secondaryCategoryIds(),
                        patch.businessStatus(),
                        patch.location(),
                        normalizedPriceLevel,
                        normalizedAreaId,
                        patch.clearPriceLevel(),
                        patch.clearAreaId());
        return places.update(id, normalizedPatch);
    }
}
