package com.socialapp.fanpage.repository;

import com.socialapp.fanpage.entity.FanpageSelfDeclaredProfile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FanpageSelfDeclaredProfileRepository extends JpaRepository<FanpageSelfDeclaredProfile, String> {

    void deleteByFanpageId(String fanpageId);

    void deleteByPlaceIdAndFanpageIdNot(String placeId, String fanpageId);
}
