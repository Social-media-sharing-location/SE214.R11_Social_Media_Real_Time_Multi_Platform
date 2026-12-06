package com.socialapp.recommendation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** The AI result for one review text. {@code contentHash} says which text it was computed from. */
@Entity
@Table(name = "review_analysis")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class ReviewAnalysis {

    @Id
    private String reviewId;

    @Column(nullable = false)
    private String contentHash;

    @Column(nullable = false)
    private Instant analyzedAt;

    @Column(nullable = false)
    private String provider;

    @Column(nullable = false)
    private String model;

    @Convert(converter = VectorConverter.class)
    private double[] embedding;
}
