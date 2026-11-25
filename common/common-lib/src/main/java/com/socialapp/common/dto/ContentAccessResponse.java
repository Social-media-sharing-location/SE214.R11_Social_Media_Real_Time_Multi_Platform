package com.socialapp.common.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Minimal service-to-service result for checking access to a content target. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContentAccessResponse(boolean exists, boolean accessible, String ownerId, String denialCode) {

    public static final String DENIAL_PLACE_CLOSED = "PLACE_CLOSED";

    @JsonCreator
    public ContentAccessResponse(
            @JsonProperty("exists") boolean exists,
            @JsonProperty("accessible") boolean accessible,
            @JsonProperty("ownerId") String ownerId,
            @JsonProperty("denialCode") String denialCode) {
        this.exists = exists;
        this.accessible = accessible;
        this.ownerId = ownerId;
        this.denialCode = denialCode;
    }

    public ContentAccessResponse(boolean exists, boolean accessible, String ownerId) {
        this(exists, accessible, ownerId, null);
    }
}
