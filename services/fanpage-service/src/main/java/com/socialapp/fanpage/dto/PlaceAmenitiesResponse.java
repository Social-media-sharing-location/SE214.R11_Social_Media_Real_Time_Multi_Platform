package com.socialapp.fanpage.dto;

import java.util.List;

public record PlaceAmenitiesResponse(
        String placeId,
        String fanpageId,
        List<String> amenityIds
) {
}
