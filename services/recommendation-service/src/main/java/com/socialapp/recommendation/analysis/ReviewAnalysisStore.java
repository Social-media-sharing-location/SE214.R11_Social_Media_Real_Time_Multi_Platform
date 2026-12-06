package com.socialapp.recommendation.analysis;

import com.socialapp.recommendation.entity.ReviewAnalysis;
import com.socialapp.recommendation.entity.ReviewAspect;
import com.socialapp.recommendation.repository.ReviewAnalysisRepository;
import com.socialapp.recommendation.repository.ReviewAspectRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Persists one review's analysis atomically, replacing any older analysis of the same review. */
@Component
@RequiredArgsConstructor
class ReviewAnalysisStore {

    private final ReviewAnalysisRepository analyses;
    private final ReviewAspectRepository aspects;

    @Transactional
    void replace(ReviewAnalysis analysis, List<ReviewAspect> newAspects) {
        aspects.deleteByReviewId(analysis.getReviewId());
        analyses.save(analysis);
        aspects.saveAll(newAspects);
    }
}
