package com.socialapp.fanpage.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.fanpage.dto.SubmitVerificationRequest;
import com.socialapp.fanpage.dto.VerificationDecisionRequest;
import com.socialapp.fanpage.dto.VerificationResponse;
import com.socialapp.fanpage.entity.VerificationStatus;
import com.socialapp.fanpage.service.FanpageVerificationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping
@RequiredArgsConstructor
public class FanpageVerificationController {

    private final FanpageVerificationService verificationService;

    @PostMapping("/api/fanpage-verifications")
    public ResponseEntity<ApiResponse<VerificationResponse>> submit(
            @Valid @RequestBody SubmitVerificationRequest request) {
        VerificationResponse response = verificationService.submitVerification(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Verification request submitted", response));
    }

    @PostMapping("/api/pages/{id}/verifications")
    public ResponseEntity<ApiResponse<VerificationResponse>> submitForPage(
            @PathVariable String id,
            @Valid @RequestBody SubmitVerificationRequest request) {
        SubmitVerificationRequest payload = request.withFanpageId(id);
        VerificationResponse response = verificationService.submitVerification(payload);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Verification request submitted", response));
    }

    @GetMapping("/api/fanpage-verifications/{id}")
    public ResponseEntity<ApiResponse<VerificationResponse>> getById(@PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.success(verificationService.getVerification(id)));
    }

    @GetMapping("/api/fanpage-verifications")
    public ResponseEntity<ApiResponse<PageResponse<VerificationResponse>>> list(
            @RequestParam(required = false) VerificationStatus status,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.success(PageResponse.from(verificationService.listVerifications(status, pageable))));
    }

    @GetMapping("/api/fanpage-verifications/me")
    public ResponseEntity<ApiResponse<PageResponse<VerificationResponse>>> myVerifications(
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.success(PageResponse.from(verificationService.myVerifications(pageable))));
    }

    @PostMapping("/api/fanpage-verifications/{id}/decision")
    public ResponseEntity<ApiResponse<VerificationResponse>> decide(
            @PathVariable String id,
            @Valid @RequestBody VerificationDecisionRequest request) {
        VerificationResponse response = verificationService.reviewDecision(id, request);
        return ResponseEntity.ok(ApiResponse.success("Decision recorded", response));
    }
}
