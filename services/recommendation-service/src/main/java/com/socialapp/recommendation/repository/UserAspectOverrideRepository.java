package com.socialapp.recommendation.repository;

import com.socialapp.recommendation.entity.UserAspectOverride;
import com.socialapp.recommendation.entity.UserAspectOverrideId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface UserAspectOverrideRepository extends JpaRepository<UserAspectOverride, UserAspectOverrideId> {

    List<UserAspectOverride> findByUserIdAndHiddenTrue(String userId);
}
