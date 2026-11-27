package com.socialapp.fanpage.dto;

import java.util.List;

public record PlacesByAmenitiesResponse(
        List<String> amenityIds,
        List<String> placeIds
) {
}
