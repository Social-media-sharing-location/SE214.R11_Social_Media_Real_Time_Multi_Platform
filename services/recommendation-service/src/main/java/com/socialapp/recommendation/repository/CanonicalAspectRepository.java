package com.socialapp.recommendation.repository;

import com.socialapp.recommendation.entity.CanonicalAspect;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CanonicalAspectRepository extends JpaRepository<CanonicalAspect, String> {

    List<CanonicalAspect> findByOfficialAttributeIdIsNull();

    Optional<CanonicalAspect> findByNormalizedLabel(String normalizedLabel);
}
