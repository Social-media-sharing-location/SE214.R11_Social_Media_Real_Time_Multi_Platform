package com.socialapp.post.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Place của một chi nhánh vật lý. {@code primaryCategoryId}/{@code secondaryCategoryIds} giữ nguyên hợp đồng cũ;
 * {@code primaryCategory}/{@code secondaryCategories} bổ sung tên danh mục và {@code rating}/{@code reviewCount}
 * phản ánh điểm đánh giá hiện hành để client hiển thị kết quả tìm kiếm/bộ lọc.
 */
public record PlaceResponse(String id, String name, String primaryCategoryId,
                            List<String> secondaryCategoryIds, String businessStatus,
                            String recordStatus, Location location,
                            Category primaryCategory, List<Category> secondaryCategories,
                            @JsonInclude(JsonInclude.Include.ALWAYS) Double rating,
                            int reviewCount,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String mergedIntoPlaceId,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String relocatedToPlaceId,
                            @JsonInclude(JsonInclude.Include.ALWAYS) String priceLevel,
                            @JsonInclude(JsonInclude.Include.ALWAYS) Area area,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String coverImageUrl,
                            @JsonInclude(JsonInclude.Include.NON_NULL) OutingVenueFacts outingFacts) {
    public PlaceResponse(String id, String name, String primaryCategoryId,
                         List<String> secondaryCategoryIds, String businessStatus,
                         String recordStatus, Location location,
                         Category primaryCategory, List<Category> secondaryCategories) {
        this(id, name, primaryCategoryId, secondaryCategoryIds, businessStatus, recordStatus,
                location, primaryCategory, secondaryCategories, null, 0, null, null, null, null, null, null);
    }

    public PlaceResponse(String id, String name, String primaryCategoryId,
                         List<String> secondaryCategoryIds, String businessStatus,
                         String recordStatus, Location location,
                         Category primaryCategory, List<Category> secondaryCategories,
                         Double rating, int reviewCount) {
        this(id, name, primaryCategoryId, secondaryCategoryIds, businessStatus, recordStatus,
                location, primaryCategory, secondaryCategories, rating, reviewCount, null, null, null, null, null, null);
    }

    public PlaceResponse(String id, String name, String primaryCategoryId,
                         List<String> secondaryCategoryIds, String businessStatus,
                         String recordStatus, Location location,
                         Category primaryCategory, List<Category> secondaryCategories,
                         Double rating, int reviewCount,
                         String priceLevel, Area area) {
        this(id, name, primaryCategoryId, secondaryCategoryIds, businessStatus, recordStatus,
                location, primaryCategory, secondaryCategories, rating, reviewCount, null, null, priceLevel, area, null, null);
    }

    public PlaceResponse(String id, String name, String primaryCategoryId,
                         List<String> secondaryCategoryIds, String businessStatus,
                         String recordStatus, Location location,
                         Category primaryCategory, List<Category> secondaryCategories,
                         Double rating, int reviewCount,
                         String mergedIntoPlaceId, String relocatedToPlaceId,
                         String priceLevel, Area area) {
        this(id, name, primaryCategoryId, secondaryCategoryIds, businessStatus, recordStatus,
                location, primaryCategory, secondaryCategories, rating, reviewCount,
                mergedIntoPlaceId, relocatedToPlaceId, priceLevel, area, null, null);
    }

    public PlaceResponse(String id, String name, String primaryCategoryId,
                         List<String> secondaryCategoryIds, String businessStatus,
                         String recordStatus, Location location,
                         Category primaryCategory, List<Category> secondaryCategories,
                         Double rating, int reviewCount,
                         String mergedIntoPlaceId, String relocatedToPlaceId,
                         String priceLevel, Area area, String coverImageUrl) {
        this(id, name, primaryCategoryId, secondaryCategoryIds, businessStatus, recordStatus,
                location, primaryCategory, secondaryCategories, rating, reviewCount,
                mergedIntoPlaceId, relocatedToPlaceId, priceLevel, area, coverImageUrl, null);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Location(String address, Double latitude, Double longitude) {}

    public record Category(String id, String name) {}

    public record Area(String id, String name, String city) {}
}
