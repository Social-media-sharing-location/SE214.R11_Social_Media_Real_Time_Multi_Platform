package com.socialapp.recommendation.ai;

/**
 * Strategy + Adapter for text embeddings, for the same reason as {@link AspectExtractor}: interchangeable vendors
 * selected by {@code ai.provider}, plus a deterministic fake in tests.
 */
public interface EmbeddingProvider {

    /** False when no API key is set: callers must then not call {@link #embed}. */
    boolean isConfigured();

    String model();

    /**
     * @param text review content or an aspect label; never an identifier of a person (NFR-10)
     * @throws AiProviderException when the vendor call fails
     */
    double[] embed(String text);
}
