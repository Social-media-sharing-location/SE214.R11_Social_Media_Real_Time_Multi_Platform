package com.socialapp.recommendation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** One opinion of a review about a canonical aspect, with the quote that proves it. */
@Entity
@Table(name = "review_aspect")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class ReviewAspect {

    @Id
    private String id;

    @Column(nullable = false)
    private String reviewId;

    @Column(name = "aspect_key", nullable = false)
    private String aspectKey;

    private double sentiment;

    @Column(nullable = false)
    private String evidence;
}
