package com.socialapp.post.service;

import org.springframework.stereotype.Component;

/**
 * Hook for the {@code actingFanpageId} read context (PB-02): the viewer must administer that Fanpage and it must be
 * the verified Official Fanpage of the Place.
 * <p>
 * fanpage-service does not yet store a Place link or a verification flag (it only answers
 * {@code /internal/pages/{pageId}/managers/{userId}/can-post}), so no context is accepted until that data source
 * exists. Replace this bean, or its body, with a call to it once it is available.
 */
@Component
public class PlaceFanpageVerifier {
    public boolean isOfficialFanpageManager(String fanpageId, String placeId, String userId) {
        return false;
    }
}
