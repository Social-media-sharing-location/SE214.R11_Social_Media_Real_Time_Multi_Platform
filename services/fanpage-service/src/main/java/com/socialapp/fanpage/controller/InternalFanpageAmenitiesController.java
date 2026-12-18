package com.socialapp.fanpage.controller;

import com.socialapp.fanpage.dto.PlaceAmenitiesResponse;
import com.socialapp.fanpage.dto.PlacesByAmenitiesResponse;
import com.socialapp.fanpage.service.FanpagePlaceProfileService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Private service-to-service endpoints exposing self-declared Official Fanpage amenities
 * for SE214-36 Place amenity filtering (SRS BR-28, strictly outside /api/**).
 */
@Hidden
@RestController
@RequestMapping("/internal/fanpages")
@RequiredArgsConstructor
public class InternalFanpageAmenitiesController {

    private final FanpagePlaceProfileService profileService;

    @GetMapping("/place-amenities")
    public PlaceAmenitiesResponse getPlaceAmenities(@RequestParam String placeId) {
        return profileService.getPlaceAmenities(placeId);
    }

    @GetMapping("/places-by-amenities")
    public PlacesByAmenitiesResponse getPlacesByAmenities(@RequestParam List<String> amenityIds) {
        return profileService.findPlaceIdsByAmenities(amenityIds);
    }
}
