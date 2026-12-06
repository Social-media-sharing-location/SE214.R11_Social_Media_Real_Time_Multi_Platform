package com.socialapp.recommendation.ai;

import com.fasterxml.jackson.databind.JsonNode;

/** Reads the numeric array both vendors return for an embedding. */
final class EmbeddingValues {

    private EmbeddingValues() {
    }

    static double[] read(JsonNode values) {
        if (values == null || !values.isArray() || values.isEmpty()) {
            throw new AiProviderException("Embedding reply had no vector");
        }
        double[] vector = new double[values.size()];
        for (int i = 0; i < vector.length; i++) {
            vector[i] = values.get(i).asDouble();
        }
        return vector;
    }
}
