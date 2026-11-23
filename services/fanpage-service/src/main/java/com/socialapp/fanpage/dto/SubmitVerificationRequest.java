package com.socialapp.fanpage.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record SubmitVerificationRequest(
        @NotBlank(message = "Fanpage ID is required")
        String fanpageId,

        @NotBlank(message = "Place ID is required")
        String placeId,

        String businessCategory,

        @Size(max = 10, message = "Maximum 10 evidence files allowed")
        List<String> evidenceMediaIds,

        @Size(max = 10, message = "Maximum 10 evidence items allowed")
        List<EvidenceItem> evidence,

        String businessRegistration,
        String contactPhone,
        String contactEmail,
        String note
) {
    public SubmitVerificationRequest(
            String fanpageId,
            String placeId,
            String businessCategory,
            List<String> evidenceMediaIds,
            String businessRegistration,
            String contactPhone,
            String contactEmail,
            String note
    ) {
        this(fanpageId, placeId, businessCategory, evidenceMediaIds, null, businessRegistration, contactPhone, contactEmail, note);
    }

    public SubmitVerificationRequest withFanpageId(String id) {
        return new SubmitVerificationRequest(
                id,
                this.placeId,
                this.businessCategory,
                this.evidenceMediaIds,
                this.evidence,
                this.businessRegistration,
                this.contactPhone,
                this.contactEmail,
                this.note
        );
    }
}
