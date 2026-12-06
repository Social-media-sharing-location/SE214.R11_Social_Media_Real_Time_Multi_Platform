package com.socialapp.recommendation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A merged aspect: an official attribute (key = attribute id) or a free aspect such as "ổ cắm". */
@Entity
@Table(name = "canonical_aspect")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class CanonicalAspect {

    @Id
    @Column(name = "aspect_key")
    private String key;

    private String label;

    @Convert(converter = VectorConverter.class)
    private double[] labelEmbedding;

    @Column(name = "official_attribute_id")
    private String officialAttributeId;

    /** Unique for free aspects (null for official ones): see {@code AspectLabels.normalize}. */
    private String normalizedLabel;

    public boolean isOfficial() {
        return officialAttributeId != null;
    }
}
