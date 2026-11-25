package com.socialapp.post.service;

import com.socialapp.post.client.FanpageAuthorizationClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The {@code actingFanpageId} read context (PB-02, BR-09, AT-09): the viewer must be able to act for that Fanpage and
 * it must be the verified Official Fanpage of the Place. Both answers come from fanpage-service
 * ({@code is-official/{placeId}} and {@code managers/{userId}/can-post}); a failure to reach it is a 503, never a
 * silent "no" that would hide the real cause.
 */
@Component
public class PlaceFanpageVerifier {
    private final FanpageAuthorizationClient fanpages;

    @Autowired
    public PlaceFanpageVerifier(FanpageAuthorizationClient fanpages) {
        this.fanpages = fanpages;
    }

    /** Denies every context: for callers built without fanpage-service. */
    public PlaceFanpageVerifier() {
        this(null);
    }

    public boolean isOfficialFanpageManager(String fanpageId, String placeId, String userId) {
        if (fanpages == null || isBlank(fanpageId) || isBlank(placeId) || isBlank(userId)) return false;
        try {
            return fanpages.isOfficialFanpage(fanpageId, placeId) && fanpages.canManagePosts(fanpageId, userId);
        } catch (RuntimeException failure) {
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the Fanpage right now, please retry");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
