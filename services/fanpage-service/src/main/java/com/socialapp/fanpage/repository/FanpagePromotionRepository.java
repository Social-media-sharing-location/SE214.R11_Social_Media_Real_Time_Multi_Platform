package com.socialapp.fanpage.repository;

import com.socialapp.fanpage.entity.FanpagePromotion;
import com.socialapp.fanpage.entity.PromotionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FanpagePromotionRepository extends JpaRepository<FanpagePromotion, String> {

    Optional<FanpagePromotion> findByFanpageIdAndIdempotencyKey(String fanpageId, String idempotencyKey);

    Optional<FanpagePromotion> findByIdAndFanpageId(String id, String fanpageId);

    List<FanpagePromotion> findByFanpageIdOrderByPublishedAtDescCreatedAtDesc(String fanpageId);

    List<FanpagePromotion> findByPlaceIdAndStatusInOrderByPublishedAtDescCreatedAtDesc(
            String placeId,
            Collection<PromotionStatus> statuses
    );

    List<FanpagePromotion> findByStatusIn(Collection<PromotionStatus> statuses);

    void deleteByFanpageId(String fanpageId);
}
