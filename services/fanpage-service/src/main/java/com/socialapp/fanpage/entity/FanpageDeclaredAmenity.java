package com.socialapp.fanpage.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;

@Entity
@Table(
        name = "fanpage_declared_amenities",
        indexes = {
                @Index(name = "idx_fanpage_declared_amenities_place", columnList = "place_id, amenity_id"),
                @Index(name = "idx_fanpage_declared_amenities_amenity", columnList = "amenity_id, place_id")
        }
)
@IdClass(FanpageDeclaredAmenity.Key.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FanpageDeclaredAmenity {

    @Id
    @Column(name = "fanpage_id", nullable = false)
    private String fanpageId;

    @Id
    @Column(name = "amenity_id", nullable = false, length = 64)
    private String amenityId;

    @Column(name = "place_id", nullable = false)
    private String placeId;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private String fanpageId;
        private String amenityId;
    }
}
