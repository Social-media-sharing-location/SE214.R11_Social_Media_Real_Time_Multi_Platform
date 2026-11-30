package com.socialapp.post.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@FeignClient(
        name = "fanpage-service",
        contextId = "fanpageAmenitiesClient",
        fallbackFactory = FanpageAmenitiesClientFallbackFactory.class
)
public interface FanpageAmenitiesClient {

    @GetMapping("/internal/fanpages/places-by-amenities")
    PlacesByAmenitiesResponse getPlacesByAmenities(@RequestParam("amenityIds") List<String> amenityIds);

    record PlacesByAmenitiesResponse(List<String> amenityIds, List<String> placeIds) {
    }
}
