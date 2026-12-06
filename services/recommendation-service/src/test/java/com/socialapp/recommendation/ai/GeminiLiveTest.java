package com.socialapp.recommendation.ai;

import com.socialapp.recommendation.analysis.AspectResponseParser;
import com.socialapp.recommendation.analysis.ExtractedAspect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real call to Gemini through the production adapters (AC2 of SE214-80). Skipped unless GEMINI_API_KEY is set,
 * so CI never needs a key and never spends quota. Run locally with the key in the environment:
 * {@code mvn -pl services/recommendation-service -am test -Dtest=GeminiLiveTest -Dsurefire.failIfNoSpecifiedTests=false}
 */
@EnabledIfEnvironmentVariable(named = "GEMINI_API_KEY", matches = ".+")
class GeminiLiveTest {

    private static final String REVIEW = "Nhạc to quá, không học được, nhưng cà phê ngon";
    private static final List<AttributeOption> CAFE = List.of(
            new AttributeOption("drink-quality", "Chất lượng đồ uống"),
            new AttributeOption("quiet-space", "Không gian yên tĩnh"),
            new AttributeOption("study-work-friendly", "Phù hợp học tập/làm việc"),
            new AttributeOption("service-quality", "Chất lượng phục vụ"));

    private final AiProperties.Gemini settings = new AiProperties.Gemini(System.getenv("GEMINI_API_KEY"),
            envOr("GEMINI_CHAT_MODEL", "gemini-3.5-flash-lite"), envOr("GEMINI_EMBEDDING_MODEL", "gemini-embedding-001"), 768);
    private final AiProperties properties = new AiProperties("gemini", Duration.ofSeconds(5), Duration.ofSeconds(60),
            settings, null);
    private final RestClient http = RestClient.create();

    @Test
    void realGeminiReadsOfficialAndFreeAspectsWithEvidence() {
        String raw = new GeminiAspectExtractor(http, properties).extract(REVIEW, CAFE);
        List<ExtractedAspect> aspects = new AspectResponseParser().parse(raw, REVIEW, CAFE);
        aspects.forEach(a -> System.out.printf("LIVE aspect=%s attributeId=%s sentiment=%.2f evidence=\"%s\"%n",
                a.label(), a.attributeId(), a.sentiment(), a.evidence()));

        // Noise is judged negatively: either as the official quiet-space attribute or as a free "nhạc" aspect.
        assertThat(aspects).anyMatch(a -> ("quiet-space".equals(a.attributeId()) || a.label().contains("nhạc"))
                && a.sentiment() < 0);
        assertThat(aspects).anyMatch(a -> "drink-quality".equals(a.attributeId()) && a.sentiment() > 0);
        assertThat(aspects).allMatch(a -> REVIEW.contains(a.evidence()));
    }

    @Test
    void realGeminiEmbeddingHasConfiguredSize() {
        double[] vector = new GeminiEmbeddingProvider(http, properties).embed(REVIEW);
        System.out.println("LIVE embedding dimensions=" + vector.length);
        assertThat(vector).hasSize(768);
    }

    private static String envOr(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
