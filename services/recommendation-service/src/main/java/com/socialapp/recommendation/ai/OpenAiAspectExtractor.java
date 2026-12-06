package com.socialapp.recommendation.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Adapter of {@link AspectExtractor} over OpenAI's chat completions API, using {@code json_object} response mode
 * (the system prompt spells out the exact JSON shape).
 */
@Component
@ConditionalOnProperty(name = "ai.provider", havingValue = "openai")
class OpenAiAspectExtractor implements AspectExtractor {

    static final String BASE_URL = "https://api.openai.com/v1";

    private final RestClient http;
    private final AiProperties.OpenAi settings;

    OpenAiAspectExtractor(RestClient aiRestClient, AiProperties properties) {
        this.http = aiRestClient;
        this.settings = properties.openai();
    }

    @Override
    public boolean isConfigured() {
        return settings.apiKey() != null && !settings.apiKey().isBlank();
    }

    @Override
    public String provider() {
        return "openai";
    }

    @Override
    public String model() {
        return settings.chatModel();
    }

    @Override
    public String extract(String reviewContent, List<AttributeOption> categoryAttributes) {
        Map<String, Object> body = Map.of(
                "model", settings.chatModel(),
                "temperature", 0,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", AspectPrompt.SYSTEM),
                        Map.of("role", "user", "content", AspectPrompt.userMessage(reviewContent, categoryAttributes))));
        JsonNode reply = AiHttp.call("OpenAI", () -> http.post()
                .uri(BASE_URL + "/chat/completions")
                .headers(headers -> headers.setBearerAuth(settings.apiKey()))
                .body(body)
                .retrieve()
                .body(JsonNode.class));
        JsonNode text = reply == null ? null : reply.at("/choices/0/message/content");
        if (text == null || !text.isTextual()) {
            throw new AiProviderException("OpenAI returned no message content");
        }
        return text.asText();
    }
}
