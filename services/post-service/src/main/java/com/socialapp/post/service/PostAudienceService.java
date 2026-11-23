package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.repository.PostAudienceRepository;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Who sees a place-linked Post (FR-09, BR-09): one-way visibility upgrades and the per-viewer Place REVIEW list.
 */
@Service
public class PostAudienceService {
    private final PostAudienceRepository audience;
    private final PlaceLinkedPostService posts;
    private final PlaceLinkedPostAccess access;
    private final PostAccountClient accounts;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public PostAudienceService(PostAudienceRepository audience, PlaceLinkedPostService posts,
                               PlaceLinkedPostAccess access, PostAccountClient accounts) {
        this(audience, posts, access, accounts, Clock.systemUTC());
    }

    PostAudienceService(PostAudienceRepository audience, PlaceLinkedPostService posts,
                        PlaceLinkedPostAccess access, PostAccountClient accounts, Clock clock) {
        this.audience = audience;
        this.posts = posts;
        this.access = access;
        this.accounts = accounts;
        this.clock = clock;
    }

    /**
     * FRIENDS → PUBLIC is allowed after publication; PUBLIC → FRIENDS is not, because content already shown publicly
     * cannot be taken back. Repeating the current visibility is a no-op. This is not an edit (edit count unchanged).
     */
    @Transactional
    public Map<String, Object> changeVisibility(String id, JsonNode body) {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) throw new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required");
        if (body == null || !body.isObject() || body.size() != 1 || !body.path("visibility").isTextual()
                || !("PUBLIC".equals(body.get("visibility").textValue()) || "FRIENDS".equals(body.get("visibility").textValue()))) {
            throw new PostPayloadFailure(422, "INVALID_VISIBILITY", "Body must be { \"visibility\": \"PUBLIC\" | \"FRIENDS\" }");
        }
        String target = body.get("visibility").textValue();
        var account = accounts.get(actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Account is not active");
        }
        var row = audience.lockTyped(id).orElseThrow(PlaceLinkedPostAccess::notFound);
        String status = (String) row.get("publish_status");
        if (!actor.equals(row.get("author_id"))) {
            if ("PUBLISHED".equals(status)) access.resolve(row, actor);
            else throw PlaceLinkedPostAccess.notFound();
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Only the author can change visibility");
        }
        if (!"PUBLISHED".equals(status)) {
            if ("DELETED".equals(status)) throw PlaceLinkedPostAccess.notFound();
            throw new PostPayloadFailure(409, "INVALID_POST_STATE", "Visibility can only change after publication");
        }
        String current = (String) row.get("privacy");
        boolean changed = !current.equals(target);
        if (changed) {
            if ("PUBLIC".equals(current)) {
                throw new PostPayloadFailure(409, "VISIBILITY_DOWNGRADE_NOT_ALLOWED",
                        "A published Post cannot go from PUBLIC back to FRIENDS", Map.of("visibility", current));
            }
            // No outbox event: no visibility-change event type exists yet, and feeds re-check visibility on read.
            audience.updateVisibility(id, target, clock.instant());
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("postId", id);
        result.put("visibility", target);
        result.put("changed", changed);
        return result;
    }

    /** Published REVIEWs at a Place, newest first, each rendered for this viewer (anonymous where required). */
    @Transactional(readOnly = true)
    public PageResponse<JsonNode> placeReviews(String placeId, String viewer, int page, int size) {
        if (page < 0 || size < 1 || size > 50) throw new PostPayloadFailure(400, "BAD_REQUEST", "Invalid page parameters");
        if (!audience.placeVisible(placeId)) throw new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found");
        var request = PageRequest.of(page, size);
        var items = new ArrayList<JsonNode>();
        for (String id : audience.publishedReviewIds(placeId, size, request.getOffset())) {
            try {
                posts.read(id, viewer).ifPresent(items::add);
            } catch (PostPayloadFailure hidden) {
                // Blocked relationship (or a concurrent removal): leave the item out rather than reveal it.
                if (hidden.status() != 404) throw hidden;
            }
        }
        return PageResponse.from(new PageImpl<>(items, request, audience.countPublishedReviews(placeId)));
    }
}
