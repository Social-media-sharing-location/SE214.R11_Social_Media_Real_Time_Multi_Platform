package com.socialapp.post.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "fanpage-service")
public interface FanpageAuthorizationClient {

    @GetMapping("/internal/pages/{pageId}/managers/{userId}/can-post")
    boolean canManagePosts(@PathVariable("pageId") String pageId, @PathVariable("userId") String userId);

    /** True when the Fanpage is the verified Official Fanpage of the Place. */
    @GetMapping("/internal/pages/{pageId}/is-official/{placeId}")
    boolean isOfficialFanpage(@PathVariable("pageId") String pageId, @PathVariable("placeId") String placeId);

    /** Atomically rejects a dual-official conflict or moves the source's single Official Fanpage to the target Place. */
    @PutMapping("/internal/pages/places/{sourcePlaceId}/merge-into/{targetPlaceId}")
    PlaceMergeFanpageResult mergeOfficialFanpage(
            @PathVariable("sourcePlaceId") String sourcePlaceId,
            @PathVariable("targetPlaceId") String targetPlaceId);

    record PlaceMergeFanpageResult(String officialFanpageId, boolean transferred) {
    }

    /** Returns combined Official-for-Place and manager verification for Fanpage actions (SE214-42). */
    @GetMapping("/internal/pages/{pageId}/place-access")
    FanpagePlaceAccess getPlaceAccess(
            @PathVariable("pageId") String pageId,
            @RequestParam("placeId") String placeId,
            @RequestParam("userId") String userId);

    record FanpagePlaceAccess(boolean officialForPlace, boolean manager, String fanpageName) {
    }
}
