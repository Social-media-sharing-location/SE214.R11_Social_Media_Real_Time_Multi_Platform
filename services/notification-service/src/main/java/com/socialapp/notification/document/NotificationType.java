package com.socialapp.notification.document;

public enum NotificationType {
    FRIEND_REQUEST,
    COMMENT,
    REACTION,
    /** Legacy only (groups removed from SE214 P0); kept so stored notifications load. */
    GROUP,
    /** Legacy only (dating removed from SE214 P0); kept so stored notifications load. */
    MATCH,
    MESSAGE,
    TAG,
    FOLLOW,
    POST_DISCARDED,
    /** Admin approved or rejected the recipient's Place proposal. */
    PLACE_PROPOSAL,
    /** A Post that waited on the recipient's Place proposal was published. */
    PENDING_POST,
    /** A stranger or Official Fanpage sent a chat request (SE214-44). */
    CHAT_REQUEST,
    /** The recipient accepted a previously sent chat request (SE214-44). */
    CHAT_REQUEST_ACCEPTED,
    /** An Official Fanpage took over a Place where the recipient had published a REVIEW. */
    FANPAGE_TAKEOVER,
    /** Group outings were removed. MongoDB still holds notifications with this value, so reading them needs it. */
    OUTING,
    /** A new Place matches the recipient's taste based on public reviews (SE214-85). */
    PLACE_RECOMMENDATION
}
