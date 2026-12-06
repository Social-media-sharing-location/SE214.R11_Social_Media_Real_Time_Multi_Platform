package com.socialapp.recommendation.analysis;

/**
 * One validated opinion found in a review. {@code attributeId} is non-null only for an official attribute of the
 * review's category; otherwise it is a free aspect named by {@code label}.
 */
public record ExtractedAspect(String label, String attributeId, double sentiment, String evidence) {}
