package com.socialapp.fanpage.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.fanpage.dto.FanpagePlaceProfileResponse;
import com.socialapp.fanpage.service.FanpagePlaceProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public and Official-Fanpage-manager endpoints for self-declared branch information
 * (SE214-42, SRS BR-18 & BR-28).
 */
@RestController
@RequiredArgsConstructor
public class FanpagePlaceProfileController {

    private final FanpagePlaceProfileService profileService;

    @PutMapping("/api/pages/{id}/place-profile")
    public ResponseEntity<ApiResponse<FanpagePlaceProfileResponse>> updateProfile(
            @PathVariable String id,
            @RequestBody(required = false) String rawBody) {
        FanpagePlaceProfileResponse updated = profileService.updateProfile(id, rawBody);
        return ResponseEntity.ok(ApiResponse.success("Fanpage self-declared profile updated", updated));
    }

    @GetMapping("/api/pages/{id}/place-profile")
    public ResponseEntity<ApiResponse<FanpagePlaceProfileResponse>> getProfileByFanpage(@PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.success(profileService.getProfileByFanpageId(id)));
    }

    @GetMapping("/api/places/{placeId}/fanpage-profile")
    public ResponseEntity<ApiResponse<FanpagePlaceProfileResponse>> getProfileByPlace(@PathVariable String placeId) {
        return ResponseEntity.ok(ApiResponse.success(profileService.getProfileByPlaceId(placeId)));
    }
}
