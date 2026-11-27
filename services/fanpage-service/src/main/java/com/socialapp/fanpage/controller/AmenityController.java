package com.socialapp.fanpage.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.fanpage.dto.AmenityDefinitionResponse;
import com.socialapp.fanpage.service.FanpagePlaceProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/amenities")
@RequiredArgsConstructor
public class AmenityController {

    private final FanpagePlaceProfileService profileService;

    @GetMapping
    public ResponseEntity<ApiResponse<List<AmenityDefinitionResponse>>> listAmenities() {
        return ResponseEntity.ok(ApiResponse.success(profileService.listAmenityDefinitions()));
    }
}
