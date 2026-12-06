package com.socialapp.recommendation.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * AI provider settings. Keys are read from the environment only (see application.yml); this record is never
 * logged or serialised, so a key cannot leak through it (NFR-06).
 */
@ConfigurationProperties(prefix = "ai")
public record AiProperties(String provider, Duration connectTimeout, Duration readTimeout, Gemini gemini, OpenAi openai) {

    public record Gemini(String apiKey, String chatModel, String embeddingModel, int embeddingDimensions) {}

    public record OpenAi(String apiKey, String chatModel, String embeddingModel) {}
}
