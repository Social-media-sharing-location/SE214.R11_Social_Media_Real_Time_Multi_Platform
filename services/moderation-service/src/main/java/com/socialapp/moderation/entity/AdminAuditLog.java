package com.socialapp.moderation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Append-only record of one administrative action. Holds who acted, on what,
 * which action, when, the outcome and the admin's reason; never passwords,
 * tokens or profile data. The id is the producer's event id, so a redelivered
 * event is stored once.
 */
@Entity
@Table(name = "admin_audit_logs", indexes = {
        @Index(name = "idx_admin_audit_logs_occurred_at", columnList = "occurred_at"),
        @Index(name = "idx_admin_audit_logs_target", columnList = "target_type,target_id"),
        @Index(name = "idx_admin_audit_logs_actor", columnList = "actor_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AdminAuditLog {

    @Id
    private String id;

    @Column(name = "actor_id", nullable = false)
    private String actorId;

    @Column(name = "action", nullable = false, length = 64)
    private String action;

    @Column(name = "target_type", nullable = false, length = 32)
    private String targetType;

    @Column(name = "target_id", nullable = false)
    private String targetId;

    @Column(name = "outcome", nullable = false, length = 16)
    private String outcome;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "detail", length = 255)
    private String detail;

    @Column(name = "source_service", nullable = false, length = 64)
    private String sourceService;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;
}
