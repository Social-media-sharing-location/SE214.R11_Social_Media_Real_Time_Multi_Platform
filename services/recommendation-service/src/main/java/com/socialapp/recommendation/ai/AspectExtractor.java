package com.socialapp.recommendation.ai;

import java.util.List;

/**
 * Strategy: asks an LLM for the aspects a review talks about (aspect-based sentiment analysis).
 *
 * <p>Pattern and reason: several vendors (Gemini, OpenAI) must be interchangeable via {@code ai.provider}, and tests
 * need a deterministic stand-in that costs nothing. Each implementation is also an Adapter: it translates this
 * vendor-neutral call into the vendor's HTTP request and unwraps the vendor's reply.
 *
 * <p>Implementations return the model's raw JSON text. Parsing and validating it is vendor-independent and lives in
 * {@link com.socialapp.recommendation.analysis.AspectResponseParser}, so the same safeguards cover every provider.
 */
public interface AspectExtractor {

    /** False when no API key is set: callers must then not call {@link #extract} nor invent results. */
    boolean isConfigured();

    String provider();

    String model();

    /**
     * @param reviewContent        the review text; the ONLY user-derived data allowed to leave the service (NFR-10)
     * @param categoryAttributes   official attributes of the review's category, to be offered to the model
     * @return the model's JSON reply, exactly as received
     * @throws AiProviderException when the vendor call fails
     */
    String extract(String reviewContent, List<AttributeOption> categoryAttributes);
}
