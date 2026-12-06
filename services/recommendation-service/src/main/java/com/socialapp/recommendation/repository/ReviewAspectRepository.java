package com.socialapp.recommendation.repository;

import com.socialapp.recommendation.entity.ReviewAspect;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ReviewAspectRepository extends JpaRepository<ReviewAspect, String> {

    List<ReviewAspect> findByReviewIdIn(Collection<String> reviewIds);

    @Modifying
    @Query("delete from ReviewAspect a where a.reviewId = :reviewId")
    void deleteByReviewId(@Param("reviewId") String reviewId);
}
