package com.socialapp.post.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class PlaceLinkedPostPayload {
    private static final Set<String> TYPED_FIELDS = Set.of(
            "postType", "placeId", "placeProposalId", "visibility", "review", "mediaIds");
    private static final Set<String> FIELDS = Set.of(
            "postType", "placeId", "placeProposalId", "visibility", "review", "mediaIds", "content");
    private static final Set<String> REVIEW_PATCH_FIELDS = Set.of(
            "expectedVersion", "content", "authorScore", "attributes", "review",
            "postType", "placeId", "placeProposalId", "visibility");
    private static final Set<String> SHARE_PATCH_FIELDS = Set.of(
            "expectedVersion", "content", "mediaIds");

    private PlaceLinkedPostPayload() {}

    public static boolean isTyped(JsonNode body) {
        return TYPED_FIELDS.stream().anyMatch(body::has);
    }

    public static Optional<String> validationError(JsonNode body) {
        String type = body.path("postType").asText();
        if (!"SHARE".equals(type) && !"REVIEW".equals(type)) return Optional.of("INVALID_POST_PAYLOAD");
        boolean share = "SHARE".equals(type);
        if (body.has("placeId") == body.has("placeProposalId")
                || !nonblank(body.path(body.has("placeId") ? "placeId" : "placeProposalId"))) {
            return Optional.of("INVALID_PLACE_REFERENCE");
        }
        String visibility = body.path("visibility").asText();
        if (!"PUBLIC".equals(visibility) && !"FRIENDS".equals(visibility)) return Optional.of("INVALID_VISIBILITY");
        JsonNode content = body.path("content");
        JsonNode media = body.path("mediaIds");
        if (!onlyFields(body, FIELDS) || (share && body.has("review"))
                || (body.has("content") && !nonblank(content))
                || (body.has("mediaIds") && !validMedia(media))
                || (!body.has("content") && media.isEmpty())) return Optional.of("INVALID_POST_PAYLOAD");
        if (share) return Optional.empty();

        JsonNode review = body.path("review");
        if (!review.isObject() || !onlyFields(review, Set.of("authorScore", "attributes"))) {
            return Optional.of("INVALID_POST_PAYLOAD");
        }
        if (!validScore(review.path("authorScore"))) return Optional.of("INVALID_REVIEW_SCORE");
        if (review.has("attributes") && !validAttributes(review.path("attributes"))) return Optional.of("INVALID_ATTRIBUTE");
        return Optional.empty();
    }

    /**
     * PB-02 {@code SharePatch}: {@code expectedVersion} (integer >= 1) is required, at least one of {@code content}
     * (non-blank) or {@code mediaIds} (<= 20 unique ids) is present, and no other property is allowed — place, type
     * and visibility are not part of the edit surface, so sending them at all is a schema violation.
     */
    public static Optional<String> validationSharePatchError(JsonNode body) {
        if (body == null || !body.isObject() || !onlyFields(body, SHARE_PATCH_FIELDS)) return Optional.of("INVALID_POST_PAYLOAD");
        JsonNode ver = body.path("expectedVersion");
        if (!ver.isNumber() || !ver.canConvertToExactIntegral() || !ver.canConvertToLong() || ver.longValue() < 1) {
            return Optional.of("INVALID_POST_PAYLOAD");
        }
        if (body.has("content") && !nonblank(body.path("content"))) return Optional.of("INVALID_POST_PAYLOAD");
        if (body.has("mediaIds") && !validMedia(body.path("mediaIds"))) return Optional.of("INVALID_POST_PAYLOAD");
        if (!body.has("content") && !body.has("mediaIds")) return Optional.of("INVALID_POST_PAYLOAD");
        return Optional.empty();
    }

    public static Optional<String> validationReviewPatchError(
            JsonNode body, String currentPostType, String currentPlaceId, String currentPlaceProposalId, String currentVisibility) {
        if (!body.isObject() || !onlyFields(body, REVIEW_PATCH_FIELDS)) {
            return Optional.of("INVALID_POST_PAYLOAD");
        }
        if (body.has("postType") && !Objects.equals(body.path("postType").textValue(), currentPostType)) {
            return Optional.of("IMMUTABLE_FIELD");
        }
        if (body.has("placeId") && !Objects.equals(body.path("placeId").textValue(), currentPlaceId)) {
            return Optional.of("IMMUTABLE_FIELD");
        }
        if (body.has("placeProposalId") && !Objects.equals(body.path("placeProposalId").textValue(), currentPlaceProposalId)) {
            return Optional.of("IMMUTABLE_FIELD");
        }
        if (body.has("visibility") && !Objects.equals(body.path("visibility").textValue(), currentVisibility)) {
            return Optional.of("IMMUTABLE_FIELD");
        }
        if (!body.has("expectedVersion")) {
            return Optional.of("INVALID_POST_PAYLOAD");
        }
        JsonNode ver = body.get("expectedVersion");
        if (!ver.isNumber() || !ver.canConvertToExactIntegral() || !ver.canConvertToInt() || ver.intValue() < 1) {
            return Optional.of("INVALID_POST_PAYLOAD");
        }
        if (body.has("content") && !nonblank(body.path("content"))) {
            return Optional.of("INVALID_POST_PAYLOAD");
        }

        JsonNode review = body.path("review");
        if (body.has("review")) {
            if (!review.isObject() || !onlyFields(review, Set.of("authorScore", "attributes"))) {
                return Optional.of("INVALID_POST_PAYLOAD");
            }
        }

        JsonNode scoreNode = body.has("authorScore") ? body.path("authorScore") : review.path("authorScore");
        if (!scoreNode.isMissingNode() && !validScore(scoreNode)) {
            return Optional.of("INVALID_REVIEW_SCORE");
        }

        JsonNode attrNode = body.has("attributes") ? body.path("attributes") : review.path("attributes");
        if (!attrNode.isMissingNode() && !validAttributes(attrNode)) {
            return Optional.of("INVALID_ATTRIBUTE");
        }

        boolean hasEditField = body.has("content") || body.has("authorScore") || body.has("attributes")
                || (body.has("review") && (review.has("authorScore") || review.has("attributes")));
        if (!hasEditField) {
            return Optional.of("INVALID_POST_PAYLOAD");
        }
        return Optional.empty();
    }

    private static boolean validMedia(JsonNode media) {
        if (!media.isArray() || media.size() > 20) return false;
        Set<String> ids = new HashSet<>();
        for (JsonNode id : media) {
            if (!nonblank(id) || !ids.add(id.textValue())) return false;
        }
        return true;
    }

    private static boolean validAttributes(JsonNode attributes) {
        if (!attributes.isArray() || attributes.size() > 12) return false;
        Set<String> attributeIds = new HashSet<>();
        for (JsonNode answer : attributes) {
            if (!answer.isObject() || !onlyFields(answer, Set.of("attributeId", "score"))
                    || !nonblank(answer.path("attributeId")) || !validScore(answer.path("score"))
                    || !attributeIds.add(answer.path("attributeId").textValue())) return false;
        }
        return true;
    }

    private static boolean validScore(JsonNode score) {
        return score.isNumber() && score.canConvertToExactIntegral() && score.canConvertToInt()
                && score.intValue() >= 1 && score.intValue() <= 5;
    }

    private static boolean nonblank(JsonNode field) {
        return field.isTextual() && !field.textValue().isBlank();
    }

    private static boolean onlyFields(JsonNode body, Set<String> allowed) {
        var fields = body.fieldNames();
        while (fields.hasNext()) {
            if (!allowed.contains(fields.next())) return false;
        }
        return true;
    }
}
