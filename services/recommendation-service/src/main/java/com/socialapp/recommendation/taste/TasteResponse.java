package com.socialapp.recommendation.taste;

import java.util.List;

/**
 * The user's taste profile as the UI shows it.
 *
 * @param aiConfigured    false when no AI key is set: nothing new is analysed, only stored analyses are used
 * @param analyzedReviews reviews whose text has an up-to-date AI analysis (can lag behind {@code totalReviews})
 */
public record TasteResponse(boolean aiConfigured, int analyzedReviews, int totalReviews,
                            List<CategoryShareView> categoryMix, List<AspectView> aspects) {

    public record CategoryShareView(String categoryId, String label, double share) {}

    /** {@code attributeId} is set for official attributes only; strictness/sentiment are explained in {@link TasteProfile.AspectScore}. */
    public record AspectView(String key, String label, boolean official, String attributeId, double interest,
                             Double strictness, Double sentiment, double confidence, int supportingReviews,
                             List<String> evidence) {}
}
