package com.socialapp.recommendation.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/** Adapter of {@link EmbeddingProvider} over Gemini's {@code embedContent} API. */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "gemini", matchIfMissing = true)
class GeminiEmbeddingProvider implements EmbeddingProvider {

    private final RestClient http;
    private final AiProperties.Gemini settings;

    GeminiEmbeddingProvider(RestClient aiRestClient, AiProperties properties) {
        this.http = aiRestClient;
        this.settings = properties.gemini();
    }

    @Override
    public boolean isConfigured() {
        return settings.apiKey() != null && !settings.apiKey().isBlank();
    }

    @Override
    public String model() {
        return settings.embeddingModel();
    }

    @Override
    public double[] embed(String text) {
        // outputDimensionality keeps vectors small (storage, cosine cost); all vectors share one size.
        Map<String, Object> body = Map.of(
                "model", "models/" + settings.embeddingModel(),
                "content", Map.of("parts", List.of(Map.of("text", text))),
                "outputDimensionality", settings.embeddingDimensions());
        JsonNode reply = AiHttp.call("Gemini", () -> http.post()
                .uri(GeminiAspectExtractor.BASE_URL + "/models/{model}:embedContent", settings.embeddingModel())
                .header("x-goog-api-key", settings.apiKey())
                .body(body)
                .retrieve()
                .body(JsonNode.class));
        return EmbeddingValues.read(reply == null ? null : reply.at("/embedding/values"));
    }
}
