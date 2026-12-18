package com.socialapp.fanpage.controller;

import com.socialapp.fanpage.dto.FanpagePlaceAccessResponse;
import com.socialapp.fanpage.dto.FanpagePlaceMergeResult;
import com.socialapp.fanpage.service.FanpageService;
import com.socialapp.fanpage.service.FanpageVerificationService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Private service-to-service authorization API. It intentionally lives outside
 * the public /api/pages route so the API gateway does not expose it.
 */
@Hidden
@RestController
@RequestMapping("/internal/pages")
@RequiredArgsConstructor
public class InternalFanpageAuthorizationController {

    private final FanpageService fanpageService;
    private final FanpageVerificationService verificationService;

    @GetMapping("/{pageId}/managers/{userId}/can-post")
    public boolean canManagePosts(@PathVariable String pageId, @PathVariable String userId) {
        return fanpageService.canCreatePost(pageId, userId);
    }

    @GetMapping("/{pageId}/is-official/{placeId}")
    public boolean isOfficialFanpage(@PathVariable String pageId, @PathVariable String placeId) {
        return verificationService.isOfficialFanpage(pageId, placeId);
    }

    @GetMapping("/{pageId}/place-access")
    public FanpagePlaceAccessResponse getPlaceAccess(
            @PathVariable String pageId,
            @RequestParam String placeId,
            @RequestParam(required = false) String userId) {
        return verificationService.getPlaceAccess(pageId, placeId, userId);
    }

    @GetMapping("/places/{placeId}/official-page-id")
    public String getOfficialFanpageIdForPlace(@PathVariable String placeId) {
        return verificationService.getOfficialFanpageForPlace(placeId)
                .map(com.socialapp.fanpage.entity.Fanpage::getId)
                .orElse(null);
    }

    @PutMapping("/places/{sourcePlaceId}/merge-into/{targetPlaceId}")
    public FanpagePlaceMergeResult mergeOfficialFanpage(
            @PathVariable String sourcePlaceId, @PathVariable String targetPlaceId) {
        return verificationService.mergeOfficialFanpage(sourcePlaceId, targetPlaceId);
    }
}
