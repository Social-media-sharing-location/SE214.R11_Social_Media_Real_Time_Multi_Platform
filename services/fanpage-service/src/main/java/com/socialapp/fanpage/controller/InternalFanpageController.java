package com.socialapp.fanpage.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.fanpage.entity.PageFollower;
import com.socialapp.fanpage.service.FanpageService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Private service-to-service endpoint for fanpage follower fan-out (used by feed-service).
 * Intentionally outside /api/** so the public gateway does not route external traffic here.
 */
@Hidden
@RestController
@RequestMapping("/internal/pages")
@RequiredArgsConstructor
public class InternalFanpageController {

    private static final int MAX_INTERNAL_PAGE_SIZE = 10_000;

    private final FanpageService fanpageService;

    @GetMapping("/{id}/followers")
    public ResponseEntity<ApiResponse<PageResponse<PageFollower>>> followers(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(MAX_INTERNAL_PAGE_SIZE, Math.max(1, size));
        return ResponseEntity.ok(ApiResponse.success(
                PageResponse.from(fanpageService.listFollowers(id, PageRequest.of(safePage, safeSize)))));
    }
}
