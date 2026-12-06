package com.socialapp.recommendation.support;

import com.socialapp.recommendation.ai.EmbeddingProvider;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Test double for {@link EmbeddingProvider}: scripted vectors per text, otherwise a distinct one-hot vector. */
public class FakeEmbeddingProvider implements EmbeddingProvider {

    private static final int DIMENSIONS = 8;

    private final Map<String, double[]> vectors = new HashMap<>();
    private final List<String> receivedTexts = new ArrayList<>();
    private boolean configured = true;

    public void script(String text, double... vector) {
        vectors.put(text, vector);
    }

    public void setConfigured(boolean configured) {
        this.configured = configured;
    }

    public List<String> receivedTexts() {
        return receivedTexts;
    }

    public void reset() {
        vectors.clear();
        receivedTexts.clear();
        configured = true;
    }

    @Override
    public boolean isConfigured() {
        return configured;
    }

    @Override
    public String model() {
        return "fake-embedding";
    }

    @Override
    public double[] embed(String text) {
        receivedTexts.add(text);
        double[] scripted = vectors.get(text);
        if (scripted != null) {
            return scripted;
        }
        double[] oneHot = new double[DIMENSIONS];
        oneHot[Math.floorMod(text.hashCode(), DIMENSIONS)] = 1;
        return oneHot;
    }
}
