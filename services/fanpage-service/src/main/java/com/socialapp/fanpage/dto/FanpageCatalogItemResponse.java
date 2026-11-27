package com.socialapp.fanpage.dto;

public record FanpageCatalogItemResponse(
        String name,
        Double price,
        String currency,
        String description,
        String mediaId,
        String imageUrl
) {
}
