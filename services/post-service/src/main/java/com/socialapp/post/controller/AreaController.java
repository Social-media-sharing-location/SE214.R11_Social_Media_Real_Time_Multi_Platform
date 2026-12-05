package com.socialapp.post.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.post.dto.AreaResponse;
import com.socialapp.post.service.PlaceQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/areas")
@RequiredArgsConstructor
public class AreaController {
    private final PlaceQueryService places;

    @GetMapping
    public ApiResponse<List<AreaResponse>> listAreas() {
        return ApiResponse.success(places.listAreas());
    }
}
