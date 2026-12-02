package com.socialapp.post.dto;

import com.socialapp.common.exception.BadRequestException;

import java.util.Locale;

/**
 * Canonical Place price tiers owned by {@code post-service} ({@code SE214-77}).
 */
public enum PlacePriceLevel {
    BUDGET,
    MODERATE,
    UPSCALE,
    LUXURY;

    public static PlacePriceLevel parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("Invalid priceLevel");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return PlacePriceLevel.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Unsupported priceLevel: " + raw);
        }
    }
}
