package com.socialapp.recommendation.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.recommendation.ai.AiProviderException;
import com.socialapp.recommendation.ai.AttributeOption;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns the LLM's raw JSON into trusted {@link ExtractedAspect}s. The model is never trusted blindly:
 * <ul>
 *   <li>malformed JSON or a missing {@code aspects} array rejects the whole reply;</li>
 *   <li>an item whose {@code evidence} is not an exact substring of the review is dropped (hallucination);</li>
 *   <li>sentiment is clamped to [-1, 1]; a non-numeric one drops the item;</li>
 *   <li>an {@code attributeId} outside the review category's catalog is ignored and the item becomes a free aspect
 *       named by its label (Invariant 8.3-7: only real catalog ids may be treated as official).</li>
 * </ul>
 */
@Component
public class AspectResponseParser {

    static final int MAX_ASPECTS = 10;
    static final int MAX_LABEL_LENGTH = 60;
    static final int MAX_EVIDENCE_LENGTH = 500;

    private final ObjectMapper mapper = new ObjectMapper();

    public List<ExtractedAspect> parse(String rawJson, String reviewContent, List<AttributeOption> categoryAttributes) {
        JsonNode aspects = readAspectsArray(rawJson);
        Map<String, AttributeOption> catalog = categoryAttributes.stream()
                .collect(Collectors.toMap(AttributeOption::id, Function.identity()));
        List<ExtractedAspect> accepted = new ArrayList<>();
        for (JsonNode item : aspects) {
            if (accepted.size() == MAX_ASPECTS) {
                break;
            }
            toValidAspect(item, reviewContent, catalog).ifPresent(accepted::add);
        }
        return accepted;
    }

    private JsonNode readAspectsArray(String rawJson) {
        JsonNode root;
        try {
            root = mapper.readTree(rawJson);
        } catch (Exception malformed) {
            throw new AiProviderException("AI reply is not valid JSON");
        }
        if (root == null || !root.path("aspects").isArray()) {
            throw new AiProviderException("AI reply has no 'aspects' array");
        }
        return root.get("aspects");
    }

    private Optional<ExtractedAspect> toValidAspect(JsonNode item, String content,
                                                              Map<String, AttributeOption> catalog) {
        String evidence = item.path("evidence").asText("").trim();
        JsonNode sentimentNode = item.path("sentiment");
        if (evidence.isEmpty() || evidence.length() > MAX_EVIDENCE_LENGTH || !content.contains(evidence)
                || !sentimentNode.isNumber()) {
            return Optional.empty();
        }
        double sentiment = Math.max(-1.0, Math.min(1.0, sentimentNode.asDouble()));

        String attributeId = item.path("attributeId").asText("");
        AttributeOption official = catalog.get(attributeId);
        if (official != null) {
            return Optional.of(new ExtractedAspect(official.name(), official.id(), sentiment, evidence));
        }
        String label = item.path("aspect").asText("").trim();
        if (label.isEmpty() || label.length() > MAX_LABEL_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(new ExtractedAspect(label, null, sentiment, evidence));
    }
}
