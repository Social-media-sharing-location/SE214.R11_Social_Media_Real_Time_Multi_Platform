package com.socialapp.notification.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.notification.client.UserRelationshipClient;

/** Access policies backed by in-memory stubs instead of the post/comment/user services. */
public final class TestAccess {
    private TestAccess() {
    }

    /** Nobody is blocked and every target is readable. */
    public static NotificationAccessPolicy allowAll() {
        return new NotificationAccessPolicy(
                (post, viewer) -> new ContentAccessResponse(true, true, null),
                (comment, viewer) -> new ContentAccessResponse(true, true, null),
                (author, viewer) -> new UserRelationshipClient.Relationship(false, false));
    }

    /** Every target is readable; {@code pairs} are "a:b" blocks, applied in either direction. */
    public static NotificationAccessPolicy blocking(String... pairs) {
        java.util.Set<String> blocks = java.util.Set.of(pairs);
        return new NotificationAccessPolicy(
                (post, viewer) -> new ContentAccessResponse(true, true, null),
                (comment, viewer) -> new ContentAccessResponse(true, true, null),
                (author, viewer) -> new UserRelationshipClient.Relationship(
                        blocks.contains(author + ":" + viewer) || blocks.contains(viewer + ":" + author), false));
    }
}
