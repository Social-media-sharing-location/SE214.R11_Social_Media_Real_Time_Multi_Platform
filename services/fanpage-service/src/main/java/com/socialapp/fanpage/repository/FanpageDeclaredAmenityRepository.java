package com.socialapp.fanpage.repository;

import com.socialapp.fanpage.entity.FanpageDeclaredAmenity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface FanpageDeclaredAmenityRepository extends JpaRepository<FanpageDeclaredAmenity, FanpageDeclaredAmenity.Key> {

    List<FanpageDeclaredAmenity> findByFanpageId(String fanpageId);

    void deleteByFanpageId(String fanpageId);

    @Modifying
    @Query("update FanpageDeclaredAmenity da set da.placeId = :targetPlaceId "
            + "where da.fanpageId = :fanpageId and da.placeId = :sourcePlaceId")
    int movePlaceForFanpage(@Param("fanpageId") String fanpageId,
                            @Param("sourcePlaceId") String sourcePlaceId,
                            @Param("targetPlaceId") String targetPlaceId);

    @Query("""
            select da.placeId
            from FanpageDeclaredAmenity da
            join Fanpage f on f.id = da.fanpageId
            where f.verified = true
              and f.officialPlaceId = da.placeId
              and da.amenityId in :amenityIds
            group by da.placeId
            having count(distinct da.amenityId) = :requiredCount
            order by da.placeId asc
            """)
    List<String> findPlaceIdsHavingAllAmenities(
            @Param("amenityIds") Collection<String> amenityIds,
            @Param("requiredCount") long requiredCount);
}
