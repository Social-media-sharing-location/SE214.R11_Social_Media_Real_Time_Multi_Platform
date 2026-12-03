package com.socialapp.post.dto;

import com.socialapp.common.exception.BadRequestException;

import java.util.Locale;

/**
 * Canonical Place price tiers owned by {@code post-service} ({@code SE214-77}).
 *
 * <ul>
 *   <li>{@code BUDGET}: &lt; 50.000 VND ({@code $} · Bình dân)</li>
 *   <li>{@code MODERATE}: 50.000–150.000 VND ({@code $$} · Trung bình)</li>
 *   <li>{@code UPSCALE}: 150.000–500.000 VND ({@code $$$} · Khá cao)</li>
 *   <li>{@code LUXURY}: &gt; 500.000 VND ({@code $$$$} · Cao cấp)</li>
 * </ul>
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
