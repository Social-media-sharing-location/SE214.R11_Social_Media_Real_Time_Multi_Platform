package com.socialapp.fanpage.repository;

import com.socialapp.fanpage.entity.FanpagePlaceVerification;
import com.socialapp.fanpage.entity.VerificationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface FanpagePlaceVerificationRepository extends JpaRepository<FanpagePlaceVerification, String> {

    Optional<FanpagePlaceVerification> findByPlaceIdAndStatus(String placeId, VerificationStatus status);

    boolean existsByPlaceIdAndStatus(String placeId, VerificationStatus status);

    boolean existsByPlaceIdAndStatusAndIdNot(String placeId, VerificationStatus status, String id);

    @Query("SELECT v.status FROM FanpagePlaceVerification v WHERE v.id = :id")
    Optional<VerificationStatus> findStatusById(@Param("id") String id);

    boolean existsByFanpageIdAndPlaceIdAndStatus(String fanpageId, String placeId, VerificationStatus status);

    Optional<FanpagePlaceVerification> findByFanpageIdAndPlaceIdAndStatus(
            String fanpageId, String placeId, VerificationStatus status);

    Page<FanpagePlaceVerification> findByStatus(VerificationStatus status, Pageable pageable);

    Page<FanpagePlaceVerification> findByFanpageId(String fanpageId, Pageable pageable);

    Page<FanpagePlaceVerification> findByApplicantId(String applicantId, Pageable pageable);

    void deleteByFanpageId(String fanpageId);
}
