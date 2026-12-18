package com.socialapp.post.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.post.service.PostPayloadFailure;

import java.util.Locale;
import java.util.Set;

public final class ProposalDecisionPayload {
    private ProposalDecisionPayload() {}

    public static void validate(JsonNode body) {
        if (body == null || !body.isObject()) invalid("Invalid decision payload");
        String decision = body.path("decision").asText();
        if ("APPROVE".equals(decision)) {
            fields(body, Set.of("decision", "location", "areaId", "priceLevel"));
            if (body.has("location")) validateLocation(body.get("location"));
            areaId(body);
            priceLevel(body);
        } else if ("REJECT".equals(decision)) {
            fields(body, Set.of("decision", "reason"));
            if (!text(body.path("reason"))) invalid("A rejection reason is required");
        } else invalid("Decision must be APPROVE or REJECT");
    }

    public static String areaId(JsonNode body) {
        if (body == null || !body.has("areaId") || body.get("areaId").isNull()) {
            return null;
        }
        JsonNode node = body.get("areaId");
        if (!node.isTextual()) invalid("areaId must be a string");
        String normalized = node.textValue().trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.length() > 255) invalid("Invalid areaId");
        return normalized;
    }

    public static String priceLevel(JsonNode body) {
        if (body == null || !body.has("priceLevel") || body.get("priceLevel").isNull()) {
            return null;
        }
        JsonNode node = body.get("priceLevel");
        if (!node.isTextual()) invalid("priceLevel must be a string");
        String raw = node.textValue().trim();
        if (raw.isEmpty()) invalid("Invalid priceLevel");
        try {
            return PlacePriceLevel.parse(raw).name();
        } catch (BadRequestException ex) {
            invalid(ex.getMessage());
            return null;
        }
    }

    public static void validateLocation(JsonNode location) {
        if (!location.isObject()) invalid("Location must contain address and coordinates");
        fields(location, Set.of("address", "latitude", "longitude"));
        if (!text(location.path("address")) || !coordinate(location.path("latitude"), 90)
                || !coordinate(location.path("longitude"), 180)) {
            throw new PostPayloadFailure(422, "INVALID_LOCATION", "Approval requires an address and valid confirmed coordinates");
        }
    }

    private static boolean coordinate(JsonNode node, double max) {
        return node.isNumber() && Double.isFinite(node.doubleValue())
                && node.doubleValue() >= -max && node.doubleValue() <= max;
    }

    private static boolean text(JsonNode node) { return node.isTextual() && !node.textValue().isBlank(); }

    private static void fields(JsonNode node, Set<String> allowed) {
        node.fieldNames().forEachRemaining(field -> { if (!allowed.contains(field)) invalid("Unknown decision field: " + field); });
    }

    private static void invalid(String message) { throw new PostPayloadFailure(422, "INVALID_PROPOSAL_PAYLOAD", message); }
}
