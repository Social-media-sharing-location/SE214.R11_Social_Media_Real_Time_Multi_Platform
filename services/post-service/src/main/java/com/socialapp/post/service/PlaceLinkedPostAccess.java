package com.socialapp.post.service;

import com.socialapp.post.client.PostRelationshipClient;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Read access to a PUBLISHED place-linked Post. */
@Component
public class PlaceLinkedPostAccess {
    /** OWNER and FULL may read the Post directly; HIDDEN and BLOCKED may not. */
    public enum Mode { OWNER, FULL, HIDDEN, BLOCKED }

    private final PostRelationshipClient relationships;

    public PlaceLinkedPostAccess(PostRelationshipClient relationships) {
        this.relationships = relationships;
    }

    public Mode classify(Map<String, Object> row, String viewer) {
        boolean authenticated = viewer != null && !viewer.isBlank();
        if (authenticated && viewer.equals(row.get("author_id"))) return Mode.OWNER;
        boolean isPublic = "PUBLIC".equals(row.get("privacy"));
        if (!authenticated) return isPublic ? Mode.FULL : Mode.HIDDEN;
        var relationship = relationships.get((String) row.get("author_id"), viewer);
        if (relationship == null) {
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the relationship right now, please retry");
        }
        // Any block is BLOCKED, whatever the privacy, so every caller (including the actingFanpageId context)
        // refuses it. Callers that must not reveal a non-public post map BLOCKED to "not found" themselves.
        if (relationship.blocked()) return Mode.BLOCKED;
        return isPublic || relationship.friends() ? Mode.FULL : Mode.HIDDEN;
    }

    /** Direct read (GET /api/posts/{id}): anything the viewer may not see is reported as not found. */
    public Mode resolve(Map<String, Object> row, String viewer) {
        Mode mode = classify(row, viewer);
        if (mode == Mode.HIDDEN || mode == Mode.BLOCKED) throw notFound();
        return mode;
    }

    static PostPayloadFailure notFound() {
        return new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Post not found");
    }
}
