package com.socialapp.fanpage.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record EvidenceItem(
        @NotBlank(message = "Evidence media ID is required")
        String mediaId,

        @NotNull(message = "Evidence type is required")
        EvidenceType type
) {}
