package com.socialapp.post.dto;

import java.util.List;

public record PlacePatchRequest(String name, String primaryCategoryId, List<String> secondaryCategoryIds,
                                String businessStatus, LocationPatch location,
                                String priceLevel, String areaId) {
    public PlacePatchRequest(String name, String primaryCategoryId, List<String> secondaryCategoryIds,
                             String businessStatus, LocationPatch location) {
        this(name, primaryCategoryId, secondaryCategoryIds, businessStatus, location, null, null);
    }

    public record LocationPatch(String address, Double latitude, Double longitude) {}
}
