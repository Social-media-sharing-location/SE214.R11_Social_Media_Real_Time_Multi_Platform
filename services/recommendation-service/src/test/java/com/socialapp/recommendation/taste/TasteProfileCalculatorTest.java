package com.socialapp.recommendation.taste;

import com.socialapp.recommendation.taste.ReviewSignal.Mention;
import com.socialapp.recommendation.taste.ReviewSignal.RatedAttribute;
import com.socialapp.recommendation.taste.TasteProfile.AspectScore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** AC4: numeric behaviour of the taste maths. Reviews are dated relative to a fixed "now". */
class TasteProfileCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    private static final OfficialAttribute QUIET = new OfficialAttribute("quiet-space", "cafe", 0.40);

    private final TasteProfileCalculator calculator = new TasteProfileCalculator();

    private static ReviewSignal cafeReview(int daysAgo, List<RatedAttribute> rated, List<Mention> mentions) {
        return new ReviewSignal("cafe", "Cà phê", NOW.minusSeconds(daysAgo * 86_400L), rated, mentions, null);
    }

    private static AspectScore aspect(TasteProfile profile, String key) {
        return profile.aspects().stream().filter(a -> a.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void aReviewFromHundredEightyDaysAgoWeighsAQuarterOfToday() {
        assertThat(TasteProfileCalculator.weight(NOW, NOW)).isEqualTo(1.0);
        assertThat(TasteProfileCalculator.weight(NOW.minusSeconds(90 * 86_400L), NOW)).isCloseTo(0.5, within(1e-9));
        assertThat(TasteProfileCalculator.weight(NOW.minusSeconds(180 * 86_400L), NOW)).isCloseTo(0.25, within(1e-9));
    }

    @Test
    void ratingAnAttributeInNineOfTenCafeReviewsGivesHighInterest() {
        List<ReviewSignal> reviews = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            List<RatedAttribute> rated = i < 9 ? List.of(new RatedAttribute("quiet-space", 4, null)) : List.of();
            reviews.add(cafeReview(0, rated, List.of()));
        }

        TasteProfile profile = calculator.compute(reviews, List.of(QUIET), NOW);

        // (3*0.40 + 10*0.9) / 13
        assertThat(aspect(profile, "quiet-space").interest()).isCloseTo(10.2 / 13, within(1e-9));
        assertThat(aspect(profile, "quiet-space").interest()).isGreaterThan(0.75);
        assertThat(aspect(profile, "quiet-space").confidence()).isCloseTo(10.0 / 13, within(1e-9));
    }

    @Test
    void aSingleDataPointIsShrunkTowardsThePrior() {
        TasteProfile profile = calculator.compute(
                List.of(cafeReview(0, List.of(new RatedAttribute("quiet-space", 5, null)), List.of())),
                List.of(new OfficialAttribute("quiet-space", "cafe", 0.20)), NOW);

        // observed 1.0 but only 1 review: (3*0.20 + 1*1.0) / 4 = 0.40, not 1.0
        assertThat(aspect(profile, "quiet-space").interest()).isCloseTo(0.40, within(1e-9));
        assertThat(aspect(profile, "quiet-space").confidence()).isCloseTo(0.25, within(1e-9));
    }

    @Test
    void scoresBelowThePlaceAverageGiveNegativeStrictness() {
        TasteProfile profile = calculator.compute(List.of(
                cafeReview(0, List.of(new RatedAttribute("quiet-space", 2, 4.0)), List.of()),
                cafeReview(0, List.of(new RatedAttribute("quiet-space", 3, 3.0)), List.of())), List.of(QUIET), NOW);

        assertThat(aspect(profile, "quiet-space").strictness()).isCloseTo(-1.0, within(1e-9));
    }

    @Test
    void strictnessIsUnknownWhileNoPlaceHasAnAverage() {
        TasteProfile profile = calculator.compute(
                List.of(cafeReview(0, List.of(new RatedAttribute("quiet-space", 3, null)), List.of())),
                List.of(QUIET), NOW);

        assertThat(aspect(profile, "quiet-space").strictness()).isNull();
    }

    @Test
    void olderReviewsCountLessInStrictness() {
        TasteProfile profile = calculator.compute(List.of(
                cafeReview(0, List.of(new RatedAttribute("quiet-space", 1, 4.0)), List.of()),     // gap -3, weight 1
                cafeReview(180, List.of(new RatedAttribute("quiet-space", 5, 4.0)), List.of())),  // gap +1, weight 0.25
                List.of(QUIET), NOW);

        assertThat(aspect(profile, "quiet-space").strictness()).isCloseTo((-3.0 + 0.25) / 1.25, within(1e-9));
    }

    @Test
    void freeAspectsComeFromMentionsWithEvidenceAndSentiment() {
        TasteProfile profile = calculator.compute(List.of(
                cafeReview(0, List.of(), List.of(new Mention("free-nhac", -0.7, "Nhạc to quá"))),
                cafeReview(1, List.of(), List.of(new Mention("free-nhac", -0.9, "nhạc ồn"))),
                cafeReview(2, List.of(), List.of())), List.of(QUIET), NOW);

        AspectScore music = aspect(profile, "free-nhac");
        assertThat(music.official()).isFalse();
        assertThat(music.strictness()).isNull();
        assertThat(music.sentiment()).isNegative();
        assertThat(music.evidence()).containsExactly("nhạc ồn", "Nhạc to quá"); // strongest opinion first
        assertThat(music.interest()).isBetween(TasteProfileCalculator.FREE_ASPECT_PRIOR, 1.0);
    }

    @Test
    void evidenceIsLimitedToTwoQuotes() {
        TasteProfile profile = calculator.compute(List.of(
                cafeReview(0, List.of(), List.of(new Mention("free-view", 0.5, "view đẹp"))),
                cafeReview(1, List.of(), List.of(new Mention("free-view", 0.6, "view xịn"))),
                cafeReview(2, List.of(), List.of(new Mention("free-view", 0.7, "view tuyệt")))), List.of(), NOW);

        assertThat(aspect(profile, "free-view").evidence()).hasSize(2);
    }

    @Test
    void aspectsAreSortedByInterestAndUnshownOfficialAttributesAreOmitted() {
        TasteProfile profile = calculator.compute(List.of(
                cafeReview(0, List.of(new RatedAttribute("quiet-space", 4, null)),
                        List.of(new Mention("free-view", 0.5, "view đẹp")))),
                List.of(QUIET, new OfficialAttribute("drink-quality", "cafe", 0.9)), NOW);

        assertThat(profile.aspects()).extracting(AspectScore::key).containsExactly("quiet-space", "free-view");
        assertThat(profile.aspects().get(0).interest()).isGreaterThan(profile.aspects().get(1).interest());
    }

    @Test
    void categoryMixIsTheDecayedShareOfReviewsPerCategory() {
        ReviewSignal cafe = cafeReview(0, List.of(), List.of());
        ReviewSignal oldFood = new ReviewSignal("restaurant-food", "Ăn uống", NOW.minusSeconds(90 * 86_400L),
                List.of(), List.of(), null);

        TasteProfile profile = calculator.compute(List.of(cafe, oldFood), List.of(), NOW);

        assertThat(profile.categoryMix()).extracting(TasteProfile.CategoryShare::categoryId)
                .containsExactly("cafe", "restaurant-food");
        assertThat(profile.categoryMix().get(0).share()).isCloseTo(1.0 / 1.5, within(1e-9));
    }

    @Test
    void semanticVectorIsTheDecayWeightedMeanOfEmbeddings() {
        ReviewSignal fresh = new ReviewSignal("cafe", "Cà phê", NOW, List.of(), List.of(), new double[]{1, 0});
        ReviewSignal old = new ReviewSignal("cafe", "Cà phê", NOW.minusSeconds(90 * 86_400L), List.of(), List.of(),
                new double[]{0, 1});

        double[] vector = calculator.compute(List.of(fresh, old), List.of(), NOW).semanticVector();

        assertThat(vector[0]).isCloseTo(1.0 / 1.5, within(1e-9));
        assertThat(vector[1]).isCloseTo(0.5 / 1.5, within(1e-9));
    }

    @Test
    void noReviewsGivesAnEmptyProfile() {
        TasteProfile profile = calculator.compute(List.of(), List.of(QUIET), NOW);

        assertThat(profile.aspects()).isEmpty();
        assertThat(profile.categoryMix()).isEmpty();
        assertThat(profile.semanticVector()).isNull();
    }
}
