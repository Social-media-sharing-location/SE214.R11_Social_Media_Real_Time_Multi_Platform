package com.socialapp.post.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record PlaceResponse(String id, String name, String primaryCategoryId,
                            List<String> secondaryCategoryIds, String businessStatus,
                            String recordStatus, Location location,
                            @JsonInclude(JsonInclude.Include.ALWAYS) Double rating, int reviewCount) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Location(String address, Double latitude, Double longitude) {}

    /** Place without score data yet; {@link #withScore} fills the weighted Place score (FR-13). */
    public PlaceResponse(String id, String name, String primaryCategoryId, List<String> secondaryCategoryIds,
                         String businessStatus, String recordStatus, Location location) {
        this(id, name, primaryCategoryId, secondaryCategoryIds, businessStatus, recordStatus, location, null, 0);
    }

    public PlaceResponse withScore(Double rating, int reviewCount) {
        return new PlaceResponse(id, name, primaryCategoryId, secondaryCategoryIds, businessStatus, recordStatus,
                location, rating, reviewCount);
    }
}
