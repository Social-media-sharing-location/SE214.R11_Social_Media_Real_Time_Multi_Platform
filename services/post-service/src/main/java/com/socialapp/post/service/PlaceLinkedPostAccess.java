package com.socialapp.post.service;

import com.socialapp.post.client.PostRelationshipClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Read access to a PUBLISHED place-linked Post (FR-09, BR-09, PB-02).
 * <ul>
 *   <li>OWNER / FULL: the author, or a viewer who may read the Post directly.</li>
 *   <li>FANPAGE: a verified manager of the Place's Official Fanpage reading in {@code actingFanpageId} context;
 *       sees the author, cannot interact.</li>
 *   <li>ANONYMOUS: an outsider (guest, stranger, Follower) and a FRIENDS REVIEW. Only the Place post list shows it
 *       ({@code ANONYMOUS_READ_ONLY}); a direct read is 404.</li>
 *   <li>HIDDEN / BLOCKED: never shown.</li>
 * </ul>
 */
@Component
public class PlaceLinkedPostAccess {
    public enum Mode { OWNER, FULL, FANPAGE, ANONYMOUS, HIDDEN, BLOCKED }

    private final PostRelationshipClient relationships;
    private final PlaceFanpageVerifier fanpages;

    public PlaceLinkedPostAccess(PostRelationshipClient relationships) {
        this(relationships, new PlaceFanpageVerifier());
    }

    @Autowired
    public PlaceLinkedPostAccess(PostRelationshipClient relationships, PlaceFanpageVerifier fanpages) {
        this.relationships = relationships;
        this.fanpages = fanpages;
    }

    public Mode classify(Map<String, Object> row, String viewer) {
        return classify(row, viewer, author -> relationships.get(author, viewer));
    }

    /** One relationship lookup per author for a whole list, instead of one per Post. */
    public Function<String, PostRelationshipClient.Relationship> memoizedLookup(String viewer) {
        var cache = new HashMap<String, PostRelationshipClient.Relationship>();
        return author -> cache.computeIfAbsent(author, key -> relationships.get(key, viewer));
    }

    /**
     * Like {@link #classify(Map, String, String)} for a list: {@code actingFanpageId} was already verified once by the
     * caller (requireFanpageContext), and relationships come from the given lookup.
     */
    public Mode classifyInVerifiedContext(Map<String, Object> row, String viewer, boolean fanpageContext,
                                          Function<String, PostRelationshipClient.Relationship> lookup) {
        Mode personal = classify(row, viewer, lookup);
        return fanpageContext ? inFanpageContext(personal) : personal;
    }

    private Mode classify(Map<String, Object> row, String viewer, Function<String, PostRelationshipClient.Relationship> lookup) {
        boolean authenticated = viewer != null && !viewer.isBlank();
        if (authenticated && viewer.equals(row.get("author_id"))) return Mode.OWNER;
        boolean isPublic = "PUBLIC".equals(row.get("privacy"));
        boolean review = "REVIEW".equals(row.get("post_type"));
        if (!authenticated) return isPublic ? Mode.FULL : review ? Mode.ANONYMOUS : Mode.HIDDEN;
        PostRelationshipClient.Relationship relationship;
        try {
            relationship = lookup.apply((String) row.get("author_id"));
        } catch (PostPayloadFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the relationship right now, please retry");
        }
        if (relationship == null) {
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the relationship right now, please retry");
        }
        // Any block is BLOCKED, whatever the privacy, so every caller (including the actingFanpageId context)
        // refuses it. Callers that must not reveal a non-public post map BLOCKED to "not found" themselves.
        if (relationship.blocked()) return Mode.BLOCKED;
        if (isPublic || relationship.friends()) return Mode.FULL;
        return review ? Mode.ANONYMOUS : Mode.HIDDEN;
    }

    /**
     * Classification in an optional {@code actingFanpageId} read context. The context must be a verified Official
     * Fanpage of the Post's Place managed by the viewer (401 without a user, 403 otherwise); a block still hides.
     */
    public Mode classify(Map<String, Object> row, String viewer, String actingFanpageId) {
        if (actingFanpageId == null) return classify(row, viewer);
        requireFanpageCaller(actingFanpageId, viewer); // needs no data, so it cannot reveal anything about the post
        Mode personal = classify(row, viewer);
        // A post the viewer may not see, or whose author blocked them, is "not found" in every context. Asking
        // fanpage-service first would answer 403 and thereby confirm that the post exists.
        if (personal == Mode.BLOCKED || personal == Mode.HIDDEN) return personal;
        requireFanpageContext(actingFanpageId, (String) row.get("place_id"), viewer);
        return inFanpageContext(personal);
    }

    /**
     * BR-09: the Official Fanpage sees the author of a PUBLIC post and of a FRIENDS REVIEW (ANONYMOUS for an
     * outsider). A FRIENDS SHARE of a non-friend stays hidden, and a block always hides.
     */
    private static Mode inFanpageContext(Mode personal) {
        return switch (personal) {
            case OWNER, BLOCKED, HIDDEN -> personal;
            case FULL, ANONYMOUS, FANPAGE -> Mode.FANPAGE;
        };
    }

    public void requireFanpageContext(String fanpageId, String placeId, String viewer) {
        requireFanpageCaller(fanpageId, viewer);
        if (!fanpages.isOfficialFanpageManager(fanpageId, placeId, viewer)) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Not a manager of this Place's Official Fanpage");
        }
    }

    /** The checks that need no data: a signed-in caller (401) and a non-blank Fanpage id (403). */
    public void requireFanpageCaller(String fanpageId, String viewer) {
        if (viewer == null || viewer.isBlank()) throw new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required");
        if (fanpageId.isBlank()) throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Not a manager of this Place's Official Fanpage");
    }

    /** Direct read (GET /api/posts/{id}): only OWNER, FULL and FANPAGE; everything else is reported as not found. */
    public Mode resolve(Map<String, Object> row, String viewer) {
        return resolve(row, viewer, null);
    }

    public Mode resolve(Map<String, Object> row, String viewer, String actingFanpageId) {
        Mode mode = classify(row, viewer, actingFanpageId);
        if (mode != Mode.OWNER && mode != Mode.FULL && mode != Mode.FANPAGE) throw notFound();
        return mode;
    }

    public Mode resolveInVerifiedContext(Map<String, Object> row, String viewer, boolean fanpageContext,
                                         Function<String, PostRelationshipClient.Relationship> lookup) {
        Mode mode = classifyInVerifiedContext(row, viewer, fanpageContext, lookup);
        if (mode != Mode.OWNER && mode != Mode.FULL && mode != Mode.FANPAGE) throw notFound();
        return mode;
    }

    static PostPayloadFailure notFound() {
        return new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Post not found");
    }
}
