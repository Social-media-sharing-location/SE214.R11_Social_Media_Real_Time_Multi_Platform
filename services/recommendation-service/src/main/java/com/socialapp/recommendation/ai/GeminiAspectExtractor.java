package com.socialapp.recommendation.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Adapter of {@link AspectExtractor} over Google Gemini's {@code generateContent} API.
 * Uses Gemini's JSON mode with a response schema so the reply is already shaped like our contract.
 */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "gemini", matchIfMissing = true)
class GeminiAspectExtractor implements AspectExtractor {

    static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta";

    private static final Map<String, Object> RESPONSE_SCHEMA = Map.of(
            "type", "OBJECT",
            "properties", Map.of("aspects", Map.of(
                    "type", "ARRAY",
                    "items", Map.of(
                            "type", "OBJECT",
                            "properties", Map.of(
                                    "aspect", Map.of("type", "STRING"),
                                    "attributeId", Map.of("type", "STRING", "nullable", true),
                                    "sentiment", Map.of("type", "NUMBER"),
                                    "evidence", Map.of("type", "STRING")),
                            "required", List.of("aspect", "sentiment", "evidence")))),
            "required", List.of("aspects"));

    private final RestClient http;
    private final AiProperties.Gemini settings;

    GeminiAspectExtractor(RestClient aiRestClient, AiProperties properties) {
        this.http = aiRestClient;
        this.settings = properties.gemini();
    }

    @Override
    public boolean isConfigured() {
        return settings.apiKey() != null && !settings.apiKey().isBlank();
    }

    @Override
    public String provider() {
        return "gemini";
    }

    @Override
    public String model() {
        return settings.chatModel();
    }

    @Override
    public String extract(String reviewContent, List<AttributeOption> categoryAttributes) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", AspectPrompt.SYSTEM))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(
                        Map.of("text", AspectPrompt.userMessage(reviewContent, categoryAttributes))))),
                "generationConfig", Map.of(
                        "temperature", 0,
                        "responseMimeType", "application/json",
                        "responseSchema", RESPONSE_SCHEMA));
        JsonNode reply = AiHttp.call("Gemini", () -> http.post()
                .uri(BASE_URL + "/models/{model}:generateContent", settings.chatModel())
                .header("x-goog-api-key", settings.apiKey())
                .body(body)
                .retrieve()
                .body(JsonNode.class));
        JsonNode text = reply == null ? null : reply.at("/candidates/0/content/parts/0/text");
        if (text == null || !text.isTextual()) {
            throw new AiProviderException("Gemini returned no text candidate");
        }
        return text.asText();
    }
}
