package com.socialapp.feed.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public record FeedRecommendations(List<Item> items) {
    public record Item(String postId, Reason reason, int authorScore) {
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static Item fromJson(JsonNode node) {
            JsonNode id = node.path("postId");
            JsonNode reason = node.path("reason");
            JsonNode score = node.path("authorScore");
            if (!id.isTextual() || !reason.isTextual() || !score.isIntegralNumber() || !score.canConvertToInt()) {
                throw new IllegalArgumentException("Invalid feed recommendation");
            }
            return new Item(id.textValue(), Reason.valueOf(reason.textValue()), score.intValue());
        }
    }

    public enum Reason {
        TASTE, FRIEND_RATED
    }
}
