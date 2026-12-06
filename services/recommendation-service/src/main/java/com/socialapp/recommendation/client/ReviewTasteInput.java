package com.socialapp.recommendation.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** post-service's {@code /internal/reviews/taste-input} reply (mirrors its DTO; there is no shared module for it). */
public record ReviewTasteInput(List<Review> reviews, List<SelectionRate> selectionRates) {

    public record Review(
            String reviewId,
            String placeId,
            String primaryCategoryId,
            String primaryCategoryName,
            String content,
            Instant publishedAt,
            long contentVersion,
            List<AttributeAnswer> attributeAnswers
    ) {}

    public record AttributeAnswer(String attributeId, String attributeName, int score, BigDecimal placeAverageScore) {}

    public record SelectionRate(String attributeId, String attributeName, String categoryId,
                                long answeredReviews, long totalReviews) {}
}
