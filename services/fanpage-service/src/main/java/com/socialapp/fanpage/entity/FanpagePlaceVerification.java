package com.socialapp.fanpage.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "fanpage_place_verifications")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FanpagePlaceVerification {

    @Id
    @Builder.Default
    private String id = UUID.randomUUID().toString();

    @Column(name = "fanpage_id", nullable = false)
    private String fanpageId;

    @Column(name = "place_id", nullable = false)
    private String placeId;

    @Column(name = "applicant_id", nullable = false)
    private String applicantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private VerificationStatus status = VerificationStatus.PENDING;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "fanpage_verification_evidence", joinColumns = @JoinColumn(name = "verification_id"))
    @Column(name = "media_id")
    @Builder.Default
    private List<String> evidenceMediaIds = new ArrayList<>();

    private String businessCategory;

    private String businessRegistration;

    private String contactPhone;

    private String contactEmail;

    @Column(columnDefinition = "TEXT")
    private String note;

    @Column(columnDefinition = "TEXT")
    private String rejectionReason;

    private String reviewedBy;

    private Instant reviewedAt;

    private Instant createdAt;

    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
