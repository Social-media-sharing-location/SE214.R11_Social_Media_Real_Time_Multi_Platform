package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.repository.PostAudienceRepository;
import com.socialapp.post.repository.PostIdempotencyRepository;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

/** PB-02 listPlacePosts and updatePostVisibility (FR-09, BR-09). */
@Service
public class PostAudienceService {
    static final String OPERATION = "UPDATE_VISIBILITY";
    static final String ANONYMOUS_DISPLAY = "Người dùng ẩn danh";
    private static final Set<String> VISIBILITY_FIELDS = Set.of("visibility", "expectedVersion");

    private final PostAudienceRepository audience;
    private final PostIdempotencyRepository idempotency;
    private final PlaceLinkedPostService posts;
    private final PlaceLinkedPostAccess access;
    private final PostAccountClient accounts;
    private final ObjectMapper mapper;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public PostAudienceService(PostAudienceRepository audience, PostIdempotencyRepository idempotency,
                               PlaceLinkedPostService posts, PlaceLinkedPostAccess access, PostAccountClient accounts,
                               ObjectMapper mapper) {
        this(audience, idempotency, posts, access, accounts, mapper, Clock.systemUTC());
    }

    PostAudienceService(PostAudienceRepository audience, PostIdempotencyRepository idempotency,
                        PlaceLinkedPostService posts, PlaceLinkedPostAccess access, PostAccountClient accounts,
                        ObjectMapper mapper, Clock clock) {
        this.audience = audience;
        this.idempotency = idempotency;
        this.posts = posts;
        this.access = access;
        this.accounts = accounts;
        this.mapper = mapper;
        this.clock = clock;
    }

    /**
     * GET /api/places/{id}/posts: published SHARE and REVIEW Posts, newest first, each projected for this viewer.
     * Outsiders get FRIENDS REVIEWs as ANONYMOUS_READ_ONLY; FRIENDS SHAREs they may not read and blocked authors'
     * Posts are left out. Kept outside {@code @Transactional} so Hikari connections are never held across Feign calls.
     */
    public PageResponse<JsonNode> listPlacePosts(String placeId, String viewer, String actingFanpageId, int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new PostPayloadFailure(400, "BAD_REQUEST", "Invalid page parameters");
        if (!audience.placeVisible(placeId)) throw new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found");
        if (actingFanpageId != null) access.requireFanpageContext(actingFanpageId, placeId, viewer);
        var request = PageRequest.of(page, size);
        // Decide visibility for every Post first (one relationship lookup per author), then page the visible ones, so
        // totalElements and the pages never include Posts this viewer cannot see.
        var lookup = access.memoizedLookup(viewer);
        var visible = new ArrayList<Map<String, Object>>();
        var modes = new ArrayList<PlaceLinkedPostAccess.Mode>();
        for (var row : audience.published(placeId)) {
            var mode = access.classifyInVerifiedContext(row, viewer, actingFanpageId != null, lookup);
            if (mode == PlaceLinkedPostAccess.Mode.OWNER || mode == PlaceLinkedPostAccess.Mode.FULL
                    || mode == PlaceLinkedPostAccess.Mode.FANPAGE || mode == PlaceLinkedPostAccess.Mode.ANONYMOUS) {
                visible.add(row);
                modes.add(mode);
            }
        }
        int from = (int) Math.min(request.getOffset(), visible.size());
        int to = Math.min(from + size, visible.size());
        var anonymousReviewIds = new ArrayList<String>();
        var fullAuthorIds = new ArrayList<String>();
        for (int i = from; i < to; i++) {
            if (modes.get(i) == PlaceLinkedPostAccess.Mode.ANONYMOUS) {
                anonymousReviewIds.add((String) visible.get(i).get("id"));
            } else {
                Object authorId = visible.get(i).get("author_id");
                if (authorId instanceof String s && !s.isBlank()) {
                    fullAuthorIds.add(s);
                }
            }
        }
        var repliesByReview = anonymousReviewIds.isEmpty()
                ? Map.<String, java.util.List<com.socialapp.post.dto.FanpageReviewReplyResponse>>of()
                : posts.fanpageRepliesByReviewIds(anonymousReviewIds);
        var displayNames = fullAuthorIds.isEmpty()
                ? Map.<String, String>of()
                : posts.resolveDisplayNames(fullAuthorIds);
        var items = new ArrayList<JsonNode>();
        for (int i = from; i < to; i++) {
            var row = visible.get(i);
            if (modes.get(i) == PlaceLinkedPostAccess.Mode.ANONYMOUS) {
                var replies = repliesByReview.getOrDefault((String) row.get("id"), java.util.List.of());
                items.add(anonymous(row, replies));
                continue;
            }
            try {
                posts.readInVerifiedContext((String) row.get("id"), viewer, actingFanpageId, lookup, displayNames).ifPresent(items::add);
            } catch (PostPayloadFailure gone) {
                if (gone.status() != 404) throw gone; // removed or blocked meanwhile
            }
        }
        return PageResponse.from(new PageImpl<>(items, request, visible.size()));
    }

    /** AnonymousReview: no author id, media URLs or other identity, all interactions off. */
    ObjectNode anonymous(Map<String, Object> row) {
        return anonymous(row, java.util.List.of());
    }

    ObjectNode anonymous(Map<String, Object> row, java.util.List<com.socialapp.post.dto.FanpageReviewReplyResponse> replies) {
        var node = mapper.createObjectNode().put("postId", (String) row.get("id")).put("postType", "REVIEW")
                .put("visibility", "FRIENDS").put("placeId", (String) row.get("place_id"))
                .put("accessMode", "ANONYMOUS_READ_ONLY");
        node.putNull("author");
        node.put("authorDisplay", ANONYMOUS_DISPLAY);
        if (row.get("content") != null) node.put("content", (String) row.get("content"));
        node.put("publishStatus", "PUBLISHED");
        node.putObject("permissions").put("canViewAuthor", false).put("canReact", false)
                .put("canComment", false).put("canRate", false);
        if (replies != null && !replies.isEmpty()) {
            node.set("fanpageReplies", mapper.valueToTree(PlaceLinkedPostService.toReplyMaps(replies)));
        }
        return node;
    }

    /**
     * PATCH /api/posts/{id}/visibility: the author may move a published Post from FRIENDS to PUBLIC only.
     * Requesting the current visibility is idempotent. The change is not an edit but moves the version.
     */
    @Transactional
    public JsonNode updateVisibility(String id, JsonNode body, String key) {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) throw new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required");
        if (body == null || !body.isObject()) throw new PostPayloadFailure(422, "INVALID_POST_PAYLOAD", "Expected a VisibilityPatch object");
        body.fieldNames().forEachRemaining(field -> {
            if (!VISIBILITY_FIELDS.contains(field)) throw new PostPayloadFailure(422, "INVALID_POST_PAYLOAD", "Unsupported field: " + field);
        });
        String target = body.path("visibility").isTextual() ? body.get("visibility").textValue() : null;
        if (!"PUBLIC".equals(target) && !"FRIENDS".equals(target)) {
            throw new PostPayloadFailure(422, "INVALID_VISIBILITY", "visibility must be PUBLIC or FRIENDS");
        }
        JsonNode expected = body.path("expectedVersion");
        if (!expected.isIntegralNumber() || !expected.canConvertToLong() || expected.longValue() < 1) {
            throw new PostPayloadFailure(422, "INVALID_POST_PAYLOAD", "expectedVersion must be an integer >= 1");
        }
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new PostPayloadFailure(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");
        }
        var account = AccountVerification.fetch(accounts, actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Account is not active");
        }
        String hash = hash(id + "\n" + target + "\n" + expected.longValue());
        idempotency.lock("visibility:" + actor + ":" + key);
        var replay = idempotency.replay(actor, OPERATION, key);
        if (replay.isPresent()) {
            if (!hash.equals(replay.get().get("request_hash"))) {
                throw new PostPayloadFailure(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another payload");
            }
            return parse((String) replay.get().get("body"));
        }

        var row = audience.lockTyped(id).orElseThrow(PlaceLinkedPostAccess::notFound);
        String status = (String) row.get("publish_status");
        if (!actor.equals(row.get("author_id"))) {
            if ("PUBLISHED".equals(status) && access.classify(row, actor) == PlaceLinkedPostAccess.Mode.FULL) {
                throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Only the author can change visibility");
            }
            throw PlaceLinkedPostAccess.notFound();
        }
        if ("DELETED".equals(status)) throw PlaceLinkedPostAccess.notFound();
        if (!"PUBLISHED".equals(status)) {
            throw new PostPayloadFailure(422, "INVALID_VISIBILITY", "Visibility can only change after publication");
        }
        String current = (String) row.get("privacy");
        if (!current.equals(target)) {
            if ("PUBLIC".equals(current)) {
                throw new PostPayloadFailure(409, "VISIBILITY_DOWNGRADE_NOT_ALLOWED",
                        "A published Post cannot go from PUBLIC back to FRIENDS");
            }
            long version = ((Number) row.get("effective_version")).longValue();
            if (version != expected.longValue()) {
                throw new PostPayloadFailure(409, "CONCURRENT_MODIFICATION", "Post was modified concurrently",
                        Map.of("currentVersion", version));
            }
            // Same order as updateReview/updateShare: an archived or merged Place is simply not found.
            if (!"ACTIVE".equals(row.get("record_status"))) throw new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found");
            String businessStatus = (String) row.get("business_status");
            if (!("ACTIVE".equals(businessStatus) || "TEMPORARILY_CLOSED".equals(businessStatus))) {
                throw new PostPayloadFailure(409, "PLACE_CLOSED", "Place does not allow this change",
                        businessStatus == null ? Map.of() : Map.of("businessStatus", businessStatus));
            }
            // No outbox event: PB-02 defines none for visibility. A FRIENDS post was fanned out only to friends' feeds
            // (FeedFanoutService.fanoutPersonal), so after FRIENDS -> PUBLIC the post is readable at the Place page,
            // on the author's profile and by direct link, but it is not added to the feeds of existing followers.
            audience.upgradeVisibility(id, target, clock.instant());
        }
        JsonNode result = posts.readWithoutDisplayNames(id, actor).orElseThrow(PlaceLinkedPostAccess::notFound);
        idempotency.remember(actor, OPERATION, key, hash, result.toString());
        return result;
    }

    private JsonNode parse(String json) {
        try { return mapper.readTree(json); }
        catch (com.fasterxml.jackson.core.JsonProcessingException failure) { throw new IllegalStateException("Invalid stored response", failure); }
    }

    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
}
