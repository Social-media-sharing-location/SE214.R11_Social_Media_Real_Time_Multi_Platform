package com.socialapp.recommendation.taste;

import com.socialapp.recommendation.taste.ReviewSignal.Mention;
import com.socialapp.recommendation.taste.ReviewSignal.RatedAttribute;
import com.socialapp.recommendation.taste.TasteProfile.AspectScore;
import com.socialapp.recommendation.taste.TasteProfile.CategoryShare;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Pure, deterministic taste maths: same reviews and same "now" always give the same profile. No I/O, no AI.
 *
 * <p>Every review gets a time-decay weight (see {@link #weight}), so recent behaviour counts more. Then:
 *
 * <pre>
 * Interest (0..1), per aspect, with W = decayed number of reviews it could have appeared in
 *   observed   official: union of  rated  = decayed share of the user's reviews in the category that scored it
 *                                  and mentioned = decayed share whose text the AI says talks about it
 *                          observed = rated + mentioned - rated*mentioned
 *              free:       observed = mentioned (decayed share of ALL the user's reviews)
 *   shrunk     (K*prior + W*observed) / (K + W)          K = 3  ("3 imaginary reviews at the platform's habit")
 *   Example: 1 review rated "quiet-space", platform rate 0.20: (3*0.20 + 1*1.0)/(3+1) = 0.40, not 1.0.
 *   Example: 9 of 10 fresh café reviews rated it, platform 0.40: (3*0.40 + 10*0.9)/13 = 0.78.
 *
 * Confidence = W / (W + K).            Example: W = 10 -> 0.77; W = 1 -> 0.25.
 * Strictness (official only) = decayed mean of (user score - place average score).
 *   Example: scores 2 and 3 on places averaging 4.0 and 3.0, equal weights -> (-2 + 0)/2 = -1.0 (demanding).
 * Sentiment = decayed mean of the AI sentiment of the user's mentions.
 * Category mix = decayed share of reviews per primary category.
 * Semantic vector = decay-weighted mean of the review embeddings.
 * </pre>
 *
 * <p>Only aspects the user actually showed (rated or mentioned) are returned, otherwise every official attribute
 * would appear with just its prior.
 */
public class TasteProfileCalculator {

    /** A review loses half its weight every 90 days: 90 days -> 0.5, 180 days -> 0.25. */
    public static final double HALF_LIFE_DAYS = 90.0;

    /** Shrinkage strength K (number of imaginary prior reviews). Larger K = slower to trust few reviews. */
    public static final double SHRINKAGE_K = 3.0;

    /** Prior for a free aspect: most reviews do not mention any given topic. */
    public static final double FREE_ASPECT_PRIOR = 0.05;

    private static final int MAX_EVIDENCE = 2;

    private record Weighted(ReviewSignal review, double weight) {}

    private record WeightedMention(Weighted source, Mention mention) {}

    /** Decay weight of a review: 0.5 ^ (ageDays / 90). Reviews dated in the future count as brand new. */
    public static double weight(Instant publishedAt, Instant now) {
        double ageDays = Math.max(0, Duration.between(publishedAt, now).toSeconds() / 86_400.0);
        return Math.pow(0.5, ageDays / HALF_LIFE_DAYS);
    }

    public TasteProfile compute(List<ReviewSignal> reviews, List<OfficialAttribute> officialAttributes, Instant now) {
        List<Weighted> weighted = reviews.stream().map(r -> new Weighted(r, weight(r.publishedAt(), now))).toList();

        List<AspectScore> aspects = new ArrayList<>();
        Set<String> officialKeys = new LinkedHashSet<>();
        for (OfficialAttribute attribute : officialAttributes) {
            officialKeys.add(attribute.attributeId());
            officialScore(attribute, weighted).ifPresent(aspects::add);
        }
        aspects.addAll(freeScores(weighted, officialKeys));
        aspects.sort(Comparator.comparingDouble(AspectScore::interest).reversed().thenComparing(AspectScore::key));

        return new TasteProfile(categoryMix(weighted), aspects, semanticVector(weighted));
    }

    private Optional<AspectScore> officialScore(OfficialAttribute attribute, List<Weighted> all) {
        List<Weighted> inCategory = all.stream()
                .filter(w -> w.review().categoryId().equals(attribute.categoryId())).toList();
        double categoryWeight = sumWeights(inCategory);
        double ratedWeight = sumWeights(inCategory.stream().filter(w -> rating(w, attribute) != null).toList());
        List<WeightedMention> mentions = mentionsOf(inCategory, attribute.attributeId());
        double mentionedWeight = mentions.stream().mapToDouble(m -> m.source().weight()).sum();
        if (ratedWeight == 0 && mentionedWeight == 0) {
            return Optional.empty();
        }
        double rated = ratedWeight / categoryWeight;
        double mentioned = mentionedWeight / categoryWeight;
        double observed = rated + mentioned - rated * mentioned;
        Set<Weighted> mentioningReviews = mentions.stream().map(WeightedMention::source).collect(Collectors.toSet());
        int supportingReviews = (int) inCategory.stream()
                .filter(w -> rating(w, attribute) != null || mentioningReviews.contains(w)).count();
        return Optional.of(new AspectScore(attribute.attributeId(), true,
                shrink(attribute.platformSelectionRate(), observed, categoryWeight),
                strictness(inCategory, attribute), meanSentiment(mentions),
                confidence(categoryWeight), supportingReviews, evidence(mentions)));
    }

    private List<AspectScore> freeScores(List<Weighted> all, Set<String> officialKeys) {
        double totalWeight = sumWeights(all);
        Map<String, List<WeightedMention>> byKey = new LinkedHashMap<>();
        for (Weighted weighted : all) {
            for (Mention mention : weighted.review().mentions()) {
                if (!officialKeys.contains(mention.aspectKey())) {
                    byKey.computeIfAbsent(mention.aspectKey(), k -> new ArrayList<>())
                            .add(new WeightedMention(weighted, mention));
                }
            }
        }
        List<AspectScore> scores = new ArrayList<>();
        byKey.forEach((key, mentions) -> {
            double mentionedWeight = mentions.stream().mapToDouble(m -> m.source().weight()).sum();
            scores.add(new AspectScore(key, false,
                    shrink(FREE_ASPECT_PRIOR, mentionedWeight / totalWeight, totalWeight),
                    null, meanSentiment(mentions), confidence(totalWeight),
                    (int) mentions.stream().map(WeightedMention::source).distinct().count(), evidence(mentions)));
        });
        return scores;
    }

    /** (K*prior + n*observed) / (K + n): with little evidence (small n) the result stays near the prior. */
    static double shrink(double prior, double observed, double n) {
        return (SHRINKAGE_K * prior + n * observed) / (SHRINKAGE_K + n);
    }

    static double confidence(double n) {
        return n / (n + SHRINKAGE_K);
    }

    private static RatedAttribute rating(Weighted weighted, OfficialAttribute attribute) {
        return weighted.review().ratedAttributes().stream()
                .filter(r -> r.attributeId().equals(attribute.attributeId())).findFirst().orElse(null);
    }

    /** Decayed mean of (score - place average) over ratings whose place already has an average; else null. */
    private Double strictness(List<Weighted> inCategory, OfficialAttribute attribute) {
        double weightedGap = 0;
        double weightSum = 0;
        for (Weighted weighted : inCategory) {
            RatedAttribute rated = rating(weighted, attribute);
            if (rated != null && rated.placeAverage() != null) {
                weightedGap += weighted.weight() * (rated.score() - rated.placeAverage());
                weightSum += weighted.weight();
            }
        }
        return weightSum == 0 ? null : weightedGap / weightSum;
    }

    private static List<WeightedMention> mentionsOf(List<Weighted> reviews, String aspectKey) {
        List<WeightedMention> found = new ArrayList<>();
        for (Weighted weighted : reviews) {
            for (Mention mention : weighted.review().mentions()) {
                if (mention.aspectKey().equals(aspectKey)) {
                    found.add(new WeightedMention(weighted, mention));
                }
            }
        }
        return found;
    }

    private static Double meanSentiment(List<WeightedMention> mentions) {
        double weightSum = mentions.stream().mapToDouble(m -> m.source().weight()).sum();
        if (weightSum == 0) {
            return null;
        }
        return mentions.stream().mapToDouble(m -> m.source().weight() * m.mention().sentiment()).sum() / weightSum;
    }

    /** Up to two distinct quotes: the strongest opinions first, newest first among equals. */
    private static List<String> evidence(List<WeightedMention> mentions) {
        return mentions.stream()
                .sorted(Comparator.comparingDouble((WeightedMention m) -> Math.abs(m.mention().sentiment())).reversed()
                        .thenComparing(m -> m.source().review().publishedAt(), Comparator.reverseOrder()))
                .map(m -> m.mention().evidence())
                .distinct()
                .limit(MAX_EVIDENCE)
                .toList();
    }

    private static List<CategoryShare> categoryMix(List<Weighted> all) {
        double total = sumWeights(all);
        Map<String, Double> weightByCategory = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        for (Weighted weighted : all) {
            weightByCategory.merge(weighted.review().categoryId(), weighted.weight(), Double::sum);
            names.putIfAbsent(weighted.review().categoryId(), weighted.review().categoryName());
        }
        return weightByCategory.entrySet().stream()
                .map(e -> new CategoryShare(e.getKey(), names.get(e.getKey()), e.getValue() / total))
                .sorted(Comparator.comparingDouble(CategoryShare::share).reversed())
                .toList();
    }

    /** Decay-weighted mean of the embeddings; vectors of a different size than the newest one are ignored. */
    private static double[] semanticVector(List<Weighted> all) {
        List<Weighted> embedded = all.stream().filter(w -> w.review().embedding() != null)
                .sorted(Comparator.comparing((Weighted w) -> w.review().publishedAt()).reversed()).toList();
        if (embedded.isEmpty()) {
            return null;
        }
        int dimensions = embedded.get(0).review().embedding().length;
        double[] sum = new double[dimensions];
        double weightSum = 0;
        for (Weighted weighted : embedded) {
            double[] embedding = weighted.review().embedding();
            if (embedding.length != dimensions) {
                continue;
            }
            for (int i = 0; i < dimensions; i++) {
                sum[i] += weighted.weight() * embedding[i];
            }
            weightSum += weighted.weight();
        }
        for (int i = 0; i < dimensions; i++) {
            sum[i] /= weightSum;
        }
        return sum;
    }

    private static double sumWeights(List<Weighted> reviews) {
        return reviews.stream().mapToDouble(Weighted::weight).sum();
    }
}
