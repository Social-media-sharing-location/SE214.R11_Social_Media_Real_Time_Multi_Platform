package com.socialapp.recommendation.analysis;

import com.socialapp.recommendation.ai.AiProviderException;
import com.socialapp.recommendation.ai.AspectExtractor;
import com.socialapp.recommendation.ai.AttributeOption;
import com.socialapp.recommendation.ai.EmbeddingProvider;
import com.socialapp.recommendation.client.ReviewTasteInput.Review;
import com.socialapp.recommendation.entity.ReviewAnalysis;
import com.socialapp.recommendation.entity.ReviewAspect;
import com.socialapp.recommendation.repository.ReviewAnalysisRepository;
import com.socialapp.recommendation.repository.ReviewAspectRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Keeps one AI analysis per review text.
 *
 * <p>Flow of {@link #ensureAnalyzed}:
 * <ol>
 *   <li>Load stored analyses; one is current only if its content hash equals sha256 of the review's text now,
 *       so an edited review is re-analysed and an unchanged one never costs a second AI call.</li>
 *   <li>If AI is configured, analyse reviews that have no current analysis (at most {@code maxNewPerRequest} per
 *       call). First CLAIM the review (see below); then extract aspects (LLM) &rarr; validate (server) &rarr; embed
 *       the text &rarr; canonicalize aspects &rarr; store. A failing review is logged and skipped; it is retried on
 *       the next request.</li>
 *   <li>Return current analyses with their aspects. Without AI configuration this is simply what is already stored;
 *       nothing is ever fabricated.</li>
 * </ol>
 * <p>Claim: the UI can fire several requests at once (two tabs, dev double-mount). Without a guard each would call
 * the AI for the same review: double cost, and the later answer would overwrite the earlier one, so the result would
 * depend on timing. {@link AnalysisClaims} makes "analyse this review" atomic: the request that wins the claim does
 * the work; a request that loses does NOT call the AI and simply uses what is stored (maybe nothing yet, the next
 * read has it). After winning, the analysis is looked up again because the previous holder may have just finished.
 * A claim left by a crashed request expires after a few minutes, so it can never block a review forever.
 *
 * <p>Only review text and attribute names reach the AI provider, never user identity (NFR-10); logs carry review ids
 * and error classes only (NFR-06).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReviewAnalysisService {

    private final AspectExtractor extractor;
    private final EmbeddingProvider embeddings;
    private final AspectResponseParser parser;
    private final AspectCanonicalizer canonicalizer;
    private final ReviewAnalysisRepository analyses;
    private final ReviewAspectRepository aspects;
    private final ReviewAnalysisStore store;
    private final AnalysisClaims claims;

    @Value("${taste.max-new-analyses-per-request:15}")
    private int maxNewPerRequest;

    public boolean isAiConfigured() {
        return extractor.isConfigured() && embeddings.isConfigured();
    }

    /**
     * @param attributesByCategory official attributes per category id, offered to the model for each review
     * @return current analyses keyed by review id
     */
    public Map<String, AnalyzedReview> ensureAnalyzed(List<Review> reviews,
                                                      Map<String, List<AttributeOption>> attributesByCategory) {
        // Bước 1: which reviews already have an analysis of their current text?
        Map<String, ReviewAnalysis> stored = analyses.findAllById(reviews.stream().map(Review::reviewId).toList())
                .stream().collect(Collectors.toMap(ReviewAnalysis::getReviewId, Function.identity()));
        Map<String, ReviewAnalysis> current = new LinkedHashMap<>();
        List<Review> pending = new ArrayList<>();
        for (Review review : reviews) {
            if (review.content() == null || review.content().isBlank()) {
                continue; // nothing to analyse
            }
            ReviewAnalysis existing = stored.get(review.reviewId());
            if (existing != null && existing.getContentHash().equals(sha256(review.content()))) {
                current.put(review.reviewId(), existing);
            } else {
                pending.add(review);
            }
        }

        // Bước 2: analyse the missing ones (bounded per request, only when AI is configured).
        if (isAiConfigured()) {
            for (Review review : pending.stream().limit(maxNewPerRequest).toList()) {
                analyzeOne(review, attributesByCategory.getOrDefault(review.primaryCategoryId(), List.of()))
                        .ifPresent(analysis -> current.put(review.reviewId(), analysis));
            }
        }

        // Bước 3: attach aspects to the current analyses.
        Map<String, List<ReviewAspect>> aspectsByReview = current.isEmpty() ? Map.of()
                : aspects.findByReviewIdIn(current.keySet()).stream()
                        .collect(Collectors.groupingBy(ReviewAspect::getReviewId));
        Map<String, AnalyzedReview> result = new LinkedHashMap<>();
        current.forEach((reviewId, analysis) ->
                result.put(reviewId, new AnalyzedReview(analysis, aspectsByReview.getOrDefault(reviewId, List.of()))));
        return result;
    }

    private Optional<ReviewAnalysis> analyzeOne(Review review, List<AttributeOption> categoryAttributes) {
        if (!claims.tryClaim(review.reviewId())) {
            log.info("Review {} is being analysed by another request, skipping", review.reviewId());
            return Optional.empty();
        }
        try {
            Optional<ReviewAnalysis> alreadyDone = analyses.findById(review.reviewId())
                    .filter(existing -> existing.getContentHash().equals(sha256(review.content())));
            if (alreadyDone.isPresent()) {
                return alreadyDone;
            }
            String raw = extractor.extract(review.content(), categoryAttributes);
            List<ExtractedAspect> extracted = parser.parse(raw, review.content(), categoryAttributes);
            double[] embedding = embeddings.embed(review.content());

            ReviewAnalysis analysis = new ReviewAnalysis(review.reviewId(), sha256(review.content()), Instant.now(),
                    extractor.provider(), extractor.model(), embedding);
            store.replace(analysis, toReviewAspects(review.reviewId(), extracted));
            return Optional.of(analysis);
        } catch (AiProviderException failure) {
            log.warn("Review {} not analysed: {}", review.reviewId(), failure.getMessage());
            return Optional.empty();
        } finally {
            claims.release(review.reviewId());
        }
    }

    /** Resolves each opinion to a canonical aspect; opinions on the same aspect in one review are merged. */
    private List<ReviewAspect> toReviewAspects(String reviewId, List<ExtractedAspect> extracted) {
        Map<String, ReviewAspect> byKey = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (ExtractedAspect item : extracted) {
            String key = item.attributeId() != null
                    ? canonicalizer.officialKey(item.attributeId(), item.label())
                    : canonicalizer.freeKey(item.label());
            ReviewAspect previous = byKey.get(key);
            if (previous == null) {
                byKey.put(key, new ReviewAspect(UUID.randomUUID().toString(), reviewId, key, item.sentiment(), item.evidence()));
                counts.put(key, 1);
            } else {
                // Same aspect twice in one review: average the sentiment, keep the first quote.
                int n = counts.merge(key, 1, Integer::sum);
                double mean = previous.getSentiment() + (item.sentiment() - previous.getSentiment()) / n;
                byKey.put(key, new ReviewAspect(previous.getId(), reviewId, key, mean, previous.getEvidence()));
            }
        }
        return new ArrayList<>(byKey.values());
    }

    static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
