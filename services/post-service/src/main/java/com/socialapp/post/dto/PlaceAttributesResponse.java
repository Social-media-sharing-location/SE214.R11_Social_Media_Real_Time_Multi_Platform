package com.socialapp.post.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * SE214-33: Aggregated Place advantages and disadvantages matching {@code PlaceAttributes}
 * in {@code docs/sprint-0/PB-02_OpenAPI.json}. Per OpenAPI {@code oneOf}, items in
 * {@code advantages} carry only {@code positiveRatio} and items in {@code disadvantages}
 * carry only {@code negativeRatio}.
 */
public record PlaceAttributesResponse(
        String placeId,
        List<AttributeResult> advantages,
        List<AttributeResult> disadvantages,
        boolean hasMore
) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AttributeResult(
            String attributeId,
            String name,
            double averageScore,
            int respondents,
            Double positiveRatio,
            Double negativeRatio
    ) {
        public static AttributeResult advantage(String attributeId, String name, double averageScore,
                                                int respondents, double positiveRatio) {
            return new AttributeResult(attributeId, name, averageScore, respondents, positiveRatio, null);
        }

        public static AttributeResult disadvantage(String attributeId, String name, double averageScore,
                                                   int respondents, double negativeRatio) {
            return new AttributeResult(attributeId, name, averageScore, respondents, null, negativeRatio);
        }
    }
}
