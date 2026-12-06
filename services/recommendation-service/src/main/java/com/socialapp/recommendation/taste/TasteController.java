package com.socialapp.recommendation.taste;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** "Gu của bạn": the caller's own taste profile. The user id is the gateway-authenticated identity only (BR-09). */
@RestController
@RequestMapping("/api/recommendations/me/taste")
@RequiredArgsConstructor
public class TasteController {

    private final TasteProfileService tasteProfiles;

    @GetMapping
    public ApiResponse<TasteResponse> myTaste() {
        return ApiResponse.success(tasteProfiles.myTaste(currentUser()));
    }

    /** "Không đúng" (hidden = true) removes an aspect from the profile; hidden = false brings it back. */
    @PutMapping("/aspects/{key}")
    public ApiResponse<Void> hideAspect(@PathVariable String key, @Valid @RequestBody HideAspectRequest request) {
        tasteProfiles.setHidden(currentUser(), key, request.hidden());
        return ApiResponse.success(null);
    }

    private static String currentUser() {
        String userId = CurrentUserContext.getUserId();
        if (userId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        return userId;
    }
}
