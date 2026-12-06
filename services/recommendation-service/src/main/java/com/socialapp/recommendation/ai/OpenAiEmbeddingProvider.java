package com.socialapp.recommendation.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/** Adapter of {@link EmbeddingProvider} over OpenAI's embeddings API. */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "openai")
class OpenAiEmbeddingProvider implements EmbeddingProvider {

    private final RestClient http;
    private final AiProperties.OpenAi settings;

    OpenAiEmbeddingProvider(RestClient aiRestClient, AiProperties properties) {
        this.http = aiRestClient;
        this.settings = properties.openai();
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
        Map<String, Object> body = Map.of("model", settings.embeddingModel(), "input", text);
        JsonNode reply = AiHttp.call("OpenAI", () -> http.post()
                .uri(OpenAiAspectExtractor.BASE_URL + "/embeddings")
                .headers(headers -> headers.setBearerAuth(settings.apiKey()))
                .body(body)
                .retrieve()
                .body(JsonNode.class));
        return EmbeddingValues.read(reply == null ? null : reply.at("/data/0/embedding"));
    }
}
