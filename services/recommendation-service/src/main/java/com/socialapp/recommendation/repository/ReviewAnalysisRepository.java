package com.socialapp.recommendation.repository;

import com.socialapp.recommendation.entity.ReviewAnalysis;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReviewAnalysisRepository extends JpaRepository<ReviewAnalysis, String> {
}
