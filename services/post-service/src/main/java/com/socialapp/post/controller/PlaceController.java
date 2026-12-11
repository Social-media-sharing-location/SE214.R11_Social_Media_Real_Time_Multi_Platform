package com.socialapp.post.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.post.dto.PlaceAttributesResponse;
import com.socialapp.post.dto.OutingVenueFacts;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PutMapping;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.dto.PlacePatchRequest;
import com.socialapp.post.service.PlaceChangeService;
import com.socialapp.post.service.PlaceQueryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

@RestController
@RequestMapping("/api/places")
public class PlaceController {
    private final PlaceQueryService places;
    private final ObjectMapper objectMapper;
    private final PlaceChangeService changes;

    @Autowired
    public PlaceController(PlaceQueryService places, ObjectMapper objectMapper, PlaceChangeService changes) {
        this.places = places;
        this.objectMapper = objectMapper;
        this.changes = changes;
    }

    public PlaceController(PlaceQueryService places, ObjectMapper objectMapper) {
        this(places, objectMapper, null);
    }

    @GetMapping
    public ApiResponse<PageResponse<PlaceResponse>> listPlaces(@RequestParam MultiValueMap<String, String> params) {
        Set<String> supported = Set.of(
                "q", "categoryId", "page", "size", "minRating",
                "attributeIds", "amenityIds", "priceLevels", "areaIds");
        if (!supported.containsAll(params.keySet())) throw new BadRequestException("Unsupported Place filter");
        for (String single : new String[]{"q", "categoryId", "minRating", "page", "size"}) {
            if (params.getOrDefault(single, List.of()).size() > 1) {
                throw new BadRequestException("Duplicate Place parameter: " + single);
            }
        }
        return ApiResponse.success(places.search(
                params.getFirst("q"),
                params.getFirst("categoryId"),
                doubleParam(params, "minRating"),
                listParam(params, "attributeIds", false, false),
                listParam(params, "amenityIds", true, false),
                listParam(params, "priceLevels", false, true),
                listParam(params, "areaIds", true, true),
                integerParam(params, "page", 0),
                integerParam(params, "size", 20)));
    }

    private static List<String> listParam(
            MultiValueMap<String, String> params,
            String name,
            boolean lowercase,
            boolean enforceRawTokenLimit) {
        if (!params.containsKey(name)) return List.of();
        List<String> rawValues = params.get(name);
        if (rawValues == null || rawValues.isEmpty()) throw new BadRequestException("Invalid " + name);
        UnaryOperator<String> normalizer = lowercase
                ? token -> token.toLowerCase(Locale.ROOT)
                : UnaryOperator.identity();
        return PlaceQueryService.normalizeFilterIds(rawValues, name, normalizer, enforceRawTokenLimit);
    }

    private static Double doubleParam(MultiValueMap<String, String> params, String name) {
        if (!params.containsKey(name)) return null;
        String raw = params.getFirst(name);
        if (raw == null || raw.isBlank()) throw new BadRequestException("Invalid " + name);
        try {
            double parsed = Double.parseDouble(raw);
            if (!Double.isFinite(parsed)) throw new BadRequestException("Invalid " + name);
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BadRequestException("Invalid " + name);
        }
    }

    private static int integerParam(MultiValueMap<String, String> params, String name, int fallback) {
        if (!params.containsKey(name)) return fallback;
        try {
            return Integer.parseInt(params.getFirst(name));
        } catch (NumberFormatException ex) {
            throw new BadRequestException("Invalid " + name);
        }
    }

    @PostMapping("/{id}/merge")
    public ApiResponse<JsonNode> mergePlace(@PathVariable String id, @RequestBody JsonNode body,
                                            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.success(changes.merge(id, body, key));
    }

    @PostMapping("/{id}/relocate")
    public ApiResponse<JsonNode> relocatePlace(@PathVariable String id, @RequestBody JsonNode body,
                                               @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.success(changes.relocate(id, body, key));
    }

    @GetMapping("/{id}")
    public ApiResponse<PlaceResponse> getPlace(@PathVariable String id) {
        return ApiResponse.success(places.getPlace(id));
    }

    @GetMapping("/{id}/attributes")
    public ApiResponse<PlaceAttributesResponse> getPlaceAttributes(
            @PathVariable String id,
            @RequestParam MultiValueMap<String, String> params) {
        if (!Set.of("expanded").containsAll(params.keySet())) {
            throw new BadRequestException("Unsupported Place attributes parameter");
        }
        boolean expanded = booleanParam(params, "expanded", false);
        return ApiResponse.success(places.attributes(id, expanded));
    }

    private static boolean booleanParam(MultiValueMap<String, String> params, String name, boolean fallback) {
        if (!params.containsKey(name)) return fallback;
        var values = params.get(name);
        if (values == null || values.isEmpty()) throw new BadRequestException("Invalid " + name);
        if (values.size() > 1) throw new BadRequestException("Duplicate Place parameter: " + name);
        String raw = values.get(0);
        if ("true".equalsIgnoreCase(raw)) return true;
        if ("false".equalsIgnoreCase(raw)) return false;
        throw new BadRequestException("Invalid " + name);
    }

    @PutMapping("/{id}/outing-facts")
    public ApiResponse<OutingVenueFacts> replaceOutingFacts(@PathVariable String id,
                                                             @Valid @RequestBody OutingVenueFacts facts) {
        return ApiResponse.success(places.replaceOutingFacts(id, facts));
    }

    @PatchMapping("/{id}")
    public ApiResponse<PlaceResponse> updatePlace(@PathVariable String id, @RequestBody JsonNode body) {
        if (body == null || !body.isObject() || body.isEmpty()) throw new BadRequestException("Invalid Place patch");
        Set<String> allowed = Set.of(
                "name", "primaryCategoryId", "secondaryCategoryIds", "businessStatus", "location", "priceLevel", "areaId");
        Set<String> nullableFields = Set.of("priceLevel", "areaId");
        body.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw new BadRequestException("Unsupported Place field: " + key);
            if (body.get(key).isNull() && !nullableFields.contains(key)) {
                throw new BadRequestException("Place fields cannot be null");
            }
        });
        for (String field : Set.of("name", "primaryCategoryId", "businessStatus", "priceLevel", "areaId")) {
            if (body.has(field) && !body.get(field).isNull() && !body.get(field).isTextual()) {
                throw new BadRequestException("Invalid Place field: " + field);
            }
        }
        if (body.has("secondaryCategoryIds")) {
            JsonNode categories = body.get("secondaryCategoryIds");
            if (!categories.isArray()) throw new BadRequestException("Invalid secondary categories");
            for (JsonNode category : categories) {
                if (!category.isTextual()) throw new BadRequestException("Invalid secondary category ID");
            }
        }
        if (body.has("location")) {
            JsonNode location = body.get("location");
            if (!location.isObject() || location.size() != 3 || !location.has("address")
                    || !location.has("latitude") || !location.has("longitude")
                    || !location.get("address").isTextual() || !location.get("latitude").isNumber()
                    || !location.get("longitude").isNumber()) {
                throw new BadRequestException("Location requires address, latitude and longitude");
            }
        }
        final PlacePatchRequest parsed;
        try {
            parsed = objectMapper.treeToValue(body, PlacePatchRequest.class);
        } catch (JsonProcessingException ex) {
            throw new BadRequestException("Invalid Place patch");
        }
        boolean clearPriceLevel = body.has("priceLevel") && body.get("priceLevel").isNull();
        boolean clearAreaId = body.has("areaId") && body.get("areaId").isNull();
        PlacePatchRequest patch = (clearPriceLevel || clearAreaId)
                ? new PlacePatchRequest(
                        parsed.name(),
                        parsed.primaryCategoryId(),
                        parsed.secondaryCategoryIds(),
                        parsed.businessStatus(),
                        parsed.location(),
                        clearPriceLevel ? null : parsed.priceLevel(),
                        clearAreaId ? null : parsed.areaId(),
                        clearPriceLevel,
                        clearAreaId)
                : parsed;
        return ApiResponse.success(places.updatePlace(id, patch));
    }
}
