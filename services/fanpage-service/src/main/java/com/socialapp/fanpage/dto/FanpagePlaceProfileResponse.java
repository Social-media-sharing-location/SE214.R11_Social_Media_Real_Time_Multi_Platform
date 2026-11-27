package com.socialapp.fanpage.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record FanpagePlaceProfileResponse(
        String fanpageId,
        String fanpageName,
        String placeId,
        boolean officialVerified,
        String dataSource,
        Map<String, String> openingHours,
        List<FanpageProfileImageResponse> galleryImages,
        List<FanpageProfileImageResponse> menuImages,
        List<FanpageProfileImageResponse> catalogImages,
        List<FanpageCatalogItemResponse> menuItems,
        List<FanpageCatalogItemResponse> catalogItems,
        List<AmenityDefinitionResponse> amenities,
        List<String> amenityIds,
        Instant updatedAt
) {
}
