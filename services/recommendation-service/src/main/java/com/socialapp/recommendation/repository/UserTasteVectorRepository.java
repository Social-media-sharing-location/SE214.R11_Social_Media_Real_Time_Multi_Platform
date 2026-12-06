package com.socialapp.recommendation.repository;

import com.socialapp.recommendation.entity.UserTasteVector;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserTasteVectorRepository extends JpaRepository<UserTasteVector, String> {
}
