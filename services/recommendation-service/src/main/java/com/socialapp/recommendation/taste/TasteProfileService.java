package com.socialapp.recommendation.taste;

import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.recommendation.ai.AttributeOption;
import com.socialapp.recommendation.analysis.AnalyzedReview;
import com.socialapp.recommendation.analysis.AspectCanonicalizer;
import com.socialapp.recommendation.analysis.ReviewAnalysisService;
import com.socialapp.recommendation.client.PostTasteClient;
import com.socialapp.recommendation.client.ReviewTasteInput;
import com.socialapp.recommendation.client.ReviewTasteInput.Review;
import com.socialapp.recommendation.client.ReviewTasteInput.SelectionRate;
import com.socialapp.recommendation.entity.CanonicalAspect;
import com.socialapp.recommendation.entity.ReviewAspect;
import com.socialapp.recommendation.entity.UserAspectOverride;
import com.socialapp.recommendation.entity.UserTasteVector;
import com.socialapp.recommendation.repository.CanonicalAspectRepository;
import com.socialapp.recommendation.repository.UserAspectOverrideRepository;
import com.socialapp.recommendation.repository.UserTasteVectorRepository;
import com.socialapp.recommendation.taste.ReviewSignal.Mention;
import com.socialapp.recommendation.taste.ReviewSignal.RatedAttribute;
import com.socialapp.recommendation.taste.TasteProfile.AspectScore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds the "Gu của bạn" profile of the CALLING user (BR-09: a user only ever sees and edits their own profile;
 * the user id comes from the gateway-set identity, never from a request parameter).
 *
 * <p>Flow of {@link #myTaste}:
 * <ol>
 *   <li>Read the user's PUBLISHED reviews, their attribute answers and platform selection rates from post-service
 *       (read-only; if post-service is down the request fails fast with 503).</li>
 *   <li>Make sure each review has an up-to-date AI analysis (aspects + embedding): reused when the text is
 *       unchanged, recomputed when edited, skipped when no AI key is configured.</li>
 *   <li>Turn reviews + analyses into {@link ReviewSignal}s and run the pure {@link TasteProfileCalculator}.</li>
 *   <li>Remove aspects the user marked "Không đúng", store the semantic vector, and map to the response.</li>
 * </ol>
 * AI-derived aspects stay internal to this service; official ratings and attributes are never changed
 * (Invariant 8.3-7, BR-32, BR-41, BR-42).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TasteProfileService {

    private final PostTasteClient postService;
    private final ReviewAnalysisService analysisService;
    private final AspectCanonicalizer canonicalizer;
    private final CanonicalAspectRepository canonicalAspects;
    private final UserAspectOverrideRepository overrides;
    private final UserTasteVectorRepository tasteVectors;
    private final Clock clock;
    private final TasteProfileCalculator calculator = new TasteProfileCalculator();

    public TasteResponse myTaste(String userId) {
        // Bước 1: reviews and platform statistics from post-service.
        ReviewTasteInput input = fetchTasteInput(userId);

        // Bước 2: AI analysis per review (reuse / re-analyse edited / skip when AI is not configured).
        Map<String, AnalyzedReview> analyzed = analysisService.ensureAnalyzed(input.reviews(), attributesByCategory(input));

        // Bước 3: compute the profile from ratings, AI mentions and embeddings.
        List<ReviewSignal> signals = input.reviews().stream().map(r -> toSignal(r, analyzed.get(r.reviewId()))).toList();
        TasteProfile profile = calculator.compute(signals, officialAttributes(input), Instant.now(clock));

        // Bước 4: apply the user's corrections, keep the semantic vector for later stories, build the response.
        Set<String> hidden = overrides.findByUserIdAndHiddenTrue(userId).stream()
                .map(UserAspectOverride::getAspectKey).collect(Collectors.toSet());
        List<AspectScore> visible = profile.aspects().stream().filter(a -> !hidden.contains(a.key())).toList();
        storeSemanticVector(userId, profile.semanticVector(), input.reviews().size());
        return toResponse(input, analyzed.size(), profile, visible);
    }

    /** Persists the user's "Không đúng" correction for one aspect of their own profile. */
    public void setHidden(String userId, String aspectKey, boolean hidden) {
        if (!canonicalAspects.existsById(aspectKey)) {
            throw new ResourceNotFoundException("Unknown aspect");
        }
        overrides.save(new UserAspectOverride(userId, aspectKey, hidden));
    }

    private ReviewTasteInput fetchTasteInput(String userId) {
        try {
            return postService.tasteInput(userId);
        } catch (RuntimeException failure) {
            // Class name only: the message of a transport error must not be echoed into logs (NFR-06).
            log.warn("post-service unavailable for taste input: {}", failure.getClass().getSimpleName());
            throw new ServiceUnavailableException("Chưa lấy được các bài review của bạn, vui lòng thử lại sau.");
        }
    }

    private static Map<String, List<AttributeOption>> attributesByCategory(ReviewTasteInput input) {
        return input.selectionRates().stream().collect(Collectors.groupingBy(SelectionRate::categoryId,
                Collectors.mapping(rate -> new AttributeOption(rate.attributeId(), rate.attributeName()), Collectors.toList())));
    }

    private static List<OfficialAttribute> officialAttributes(ReviewTasteInput input) {
        return input.selectionRates().stream()
                .map(rate -> new OfficialAttribute(rate.attributeId(), rate.categoryId(), platformRate(rate)))
                .toList();
    }

    /** Share of the category's reviews that rated the attribute; a neutral 0.25 while the category has no review. */
    private static double platformRate(SelectionRate rate) {
        return rate.totalReviews() == 0 ? 0.25 : (double) rate.answeredReviews() / rate.totalReviews();
    }

    private static ReviewSignal toSignal(Review review, AnalyzedReview analysis) {
        List<RatedAttribute> rated = review.attributeAnswers().stream()
                .map(a -> new RatedAttribute(a.attributeId(), a.score(),
                        a.placeAverageScore() == null ? null : a.placeAverageScore().doubleValue()))
                .toList();
        List<Mention> mentions = analysis == null ? List.of() : analysis.aspects().stream()
                .map((ReviewAspect a) -> new Mention(a.getAspectKey(), a.getSentiment(), a.getEvidence()))
                .toList();
        double[] embedding = analysis == null ? null : analysis.analysis().getEmbedding();
        return new ReviewSignal(review.primaryCategoryId(), review.primaryCategoryName(), review.publishedAt(),
                rated, mentions, embedding);
    }

    private void storeSemanticVector(String userId, double[] vector, int reviewCount) {
        if (vector == null) {
            return;
        }
        try {
            tasteVectors.save(new UserTasteVector(userId, vector, reviewCount, Instant.now(clock)));
        } catch (DataIntegrityViolationException concurrentRequest) {
            // A simultaneous request of the same user stored the same first row; its vector is equivalent.
        }
    }

    private TasteResponse toResponse(ReviewTasteInput input, int analyzedReviews, TasteProfile profile,
                                     List<AspectScore> visible) {
        // Official aspects get their canonical row now, so the user can hide them even if no AI ever ran.
        Map<String, String> attributeNames = input.selectionRates().stream().collect(Collectors.toMap(
                SelectionRate::attributeId, SelectionRate::attributeName, (first, second) -> first));
        visible.stream().filter(AspectScore::official)
                .forEach(a -> canonicalizer.officialKey(a.key(), attributeNames.get(a.key())));
        Map<String, CanonicalAspect> canonical = canonicalAspects.findAllById(
                visible.stream().map(AspectScore::key).toList()).stream()
                .collect(Collectors.toMap(CanonicalAspect::getKey, Function.identity()));

        List<TasteResponse.AspectView> aspects = visible.stream().map(a -> new TasteResponse.AspectView(
                a.key(), canonical.get(a.key()).getLabel(), a.official(), canonical.get(a.key()).getOfficialAttributeId(),
                a.interest(), a.strictness(), a.sentiment(), a.confidence(), a.supportingReviews(),
                a.evidence())).toList();
        List<TasteResponse.CategoryShareView> mix = profile.categoryMix().stream()
                .map(c -> new TasteResponse.CategoryShareView(c.categoryId(), c.categoryName(), c.share())).toList();
        return new TasteResponse(analysisService.isAiConfigured(), analyzedReviews, input.reviews().size(), mix, aspects);
    }
}
