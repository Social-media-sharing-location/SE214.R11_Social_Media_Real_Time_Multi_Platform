package com.socialapp.fanpage.dto;

import com.socialapp.fanpage.entity.FanpagePlaceVerification;
import com.socialapp.fanpage.entity.VerificationStatus;

import java.time.Instant;
import java.util.List;

public record VerificationResponse(
        String id,
        String fanpageId,
        String placeId,
        String applicantId,
        VerificationStatus status,
        List<String> evidenceMediaIds,
        String businessCategory,
        String businessRegistration,
        String contactPhone,
        String contactEmail,
        String note,
        String rejectionReason,
        String reviewedBy,
        Instant reviewedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static VerificationResponse from(FanpagePlaceVerification entity) {
        return new VerificationResponse(
                entity.getId(),
                entity.getFanpageId(),
                entity.getPlaceId(),
                entity.getApplicantId(),
                entity.getStatus(),
                entity.getEvidenceMediaIds(),
                entity.getBusinessCategory(),
                entity.getBusinessRegistration(),
                entity.getContactPhone(),
                entity.getContactEmail(),
                entity.getNote(),
                entity.getRejectionReason(),
                entity.getReviewedBy(),
                entity.getReviewedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
