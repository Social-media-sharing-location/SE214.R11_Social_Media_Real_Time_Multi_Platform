package com.socialapp.recommendation.taste;

import java.time.Instant;
import java.util.List;

/** Everything the profile maths needs to know about one review. */
public record ReviewSignal(
        String categoryId,
        String categoryName,
        Instant publishedAt,
        List<RatedAttribute> ratedAttributes,
        List<Mention> mentions,
        double[] embedding
) {

    /** An official attribute the author scored 1-5; {@code placeAverage} is null while the place has no average. */
    public record RatedAttribute(String attributeId, int score, Double placeAverage) {}

    /** An aspect the AI found in the text, with the author's own quote as evidence. */
    public record Mention(String aspectKey, double sentiment, String evidence) {}
}
