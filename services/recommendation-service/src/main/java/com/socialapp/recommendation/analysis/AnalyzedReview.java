package com.socialapp.recommendation.analysis;

import com.socialapp.recommendation.entity.ReviewAnalysis;
import com.socialapp.recommendation.entity.ReviewAspect;

import java.util.List;

/** A review's up-to-date analysis together with its aspects. */
public record AnalyzedReview(ReviewAnalysis analysis, List<ReviewAspect> aspects) {}
