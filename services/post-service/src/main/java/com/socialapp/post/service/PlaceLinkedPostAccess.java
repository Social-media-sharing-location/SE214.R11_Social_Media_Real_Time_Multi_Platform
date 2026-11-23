package com.socialapp.post.service;

import com.socialapp.post.client.PostRelationshipClient;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Read access to a PUBLISHED place-linked Post; anything the viewer may not see is reported as not found. */
@Component
public class PlaceLinkedPostAccess {
    public enum Mode { OWNER, FULL }

    private final PostRelationshipClient relationships;

    public PlaceLinkedPostAccess(PostRelationshipClient relationships) {
        this.relationships = relationships;
    }

    public Mode resolve(Map<String, Object> row, String viewer) {
        boolean authenticated = viewer != null && !viewer.isBlank();
        if (authenticated && viewer.equals(row.get("author_id"))) return Mode.OWNER;
        boolean isPublic = "PUBLIC".equals(row.get("privacy"));
        if (!authenticated) {
            if (!isPublic) throw notFound();
            return Mode.FULL;
        }
        var relationship = relationships.get((String) row.get("author_id"), viewer);
        if (relationship == null || relationship.blocked() || (!isPublic && !relationship.friends())) throw notFound();
        return Mode.FULL;
    }

    static PostPayloadFailure notFound() {
        return new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Post not found");
    }
}
