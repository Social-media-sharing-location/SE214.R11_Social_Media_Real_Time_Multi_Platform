package com.socialapp.post.service;

import org.springframework.stereotype.Component;

/**
 * Hook for the {@code actingFanpageId} read context (PB-02): the viewer must administer that Fanpage and it must be
 * the verified Official Fanpage of the Place.
 * <p>
 * fanpage-service already exposes {@code GET /internal/pages/{pageId}/is-official/{placeId}} (is this the verified
 * Official Fanpage of the Place) and {@code GET /internal/pages/{pageId}/managers/{userId}/can-post} (may the user act
 * for the Fanpage). This bean is not wired to them yet and still accepts no context; whether {@code can-post} is the
 * right "administers the Fanpage" check is a decision for the wiring change (SE214-37). Replace the body then.
 */
@Component
public class PlaceFanpageVerifier {
    public boolean isOfficialFanpageManager(String fanpageId, String placeId, String userId) {
        return false;
    }
}
