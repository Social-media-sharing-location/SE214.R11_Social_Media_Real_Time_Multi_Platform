package com.socialapp.fanpage.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * SE214-42 (BR-18, BR-28): Self-declared Official Fanpage branch profile stored separately
 * from canonical Place fields and community review ratings/attributes.
 */
@Entity
@Table(
        name = "fanpage_self_declared_profiles",
        uniqueConstraints = @UniqueConstraint(name = "uq_fanpage_self_declared_place", columnNames = "place_id"),
        indexes = @Index(name = "idx_fanpage_self_declared_place", columnList = "place_id")
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FanpageSelfDeclaredProfile {

    @Id
    @Column(name = "fanpage_id", nullable = false)
    private String fanpageId;

    @Column(name = "place_id", nullable = false)
    private String placeId;

    @Column(name = "opening_hours", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private String openingHoursJson = "{}";

    @Column(name = "gallery_images", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private String galleryImagesJson = "[]";

    @Column(name = "menu_images", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private String menuImagesJson = "[]";

    @Column(name = "catalog_images", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private String catalogImagesJson = "[]";

    @Column(name = "menu_items", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private String menuItemsJson = "[]";

    @Column(name = "catalog_items", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private String catalogItemsJson = "[]";

    @Column(name = "updated_by", nullable = false)
    private String updatedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
