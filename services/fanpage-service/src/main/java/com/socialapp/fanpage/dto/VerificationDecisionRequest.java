package com.socialapp.fanpage.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record VerificationDecisionRequest(
        @NotBlank(message = "Action is required")
        @Pattern(regexp = "APPROVE|REJECT", message = "Action must be APPROVE or REJECT")
        String action,

        String rejectionReason
) {}
