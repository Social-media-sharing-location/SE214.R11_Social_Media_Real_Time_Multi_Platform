package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.post.service.ProposalDecisionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/place-proposals")
@RequiredArgsConstructor
public class ProposalDecisionController {
    private final ProposalDecisionService decisions;

    @PostMapping("/{id}/decision")
    public ResponseEntity<?> decide(@PathVariable String id, @RequestBody JsonNode body,
                                    @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(decisions.decide(id, body, key)));
    }
}
