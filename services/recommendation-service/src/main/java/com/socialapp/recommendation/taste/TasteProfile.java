package com.socialapp.recommendation.taste;

import java.util.List;

/** Result of {@link TasteProfileCalculator}. {@code semanticVector} is null when no review has an embedding. */
public record TasteProfile(List<CategoryShare> categoryMix, List<AspectScore> aspects, double[] semanticVector) {

    public record CategoryShare(String categoryId, String categoryName, double share) {}

    /**
     * @param interest   0..1, how much the user cares (shrunk towards the platform prior)
     * @param strictness official attributes only: mean of (user's score - place average); negative = demanding; may be null
     * @param sentiment  mean AI sentiment of what the user wrote about it, -1..1; null if never mentioned in text
     * @param confidence 0..1, how much evidence backs {@code interest}
     * @param supportingReviews how many of the user's reviews rated or mentioned it (1 = a single data point)
     * @param evidence   up to two quotes from the user's own reviews
     */
    public record AspectScore(String key, boolean official, double interest, Double strictness, Double sentiment,
                              double confidence, int supportingReviews, List<String> evidence) {}
}
