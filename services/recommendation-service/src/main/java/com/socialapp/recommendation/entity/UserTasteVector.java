package com.socialapp.recommendation.entity;

import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Decay-weighted mean of a user's review embeddings; stored for later recommendation stories, not shown in the UI. */
@Entity
@Table(name = "user_taste_vector")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class UserTasteVector {

    @Id
    private String userId;

    @Convert(converter = VectorConverter.class)
    private double[] vector;

    private int reviewCount;

    private Instant computedAt;
}
