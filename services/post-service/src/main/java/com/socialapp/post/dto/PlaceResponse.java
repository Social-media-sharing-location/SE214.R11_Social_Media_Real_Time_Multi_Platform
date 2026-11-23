package com.socialapp.post.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Place của một chi nhánh vật lý. {@code primaryCategoryId}/{@code secondaryCategoryIds} giữ nguyên hợp đồng cũ;
 * {@code primaryCategory}/{@code secondaryCategories} bổ sung tên danh mục để client hiển thị kết quả tìm kiếm.
 */
public record PlaceResponse(String id, String name, String primaryCategoryId,
                            List<String> secondaryCategoryIds, String businessStatus,
                            String recordStatus, Location location,
                            Category primaryCategory, List<Category> secondaryCategories) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Location(String address, Double latitude, Double longitude) {}

    public record Category(String id, String name) {}
}
