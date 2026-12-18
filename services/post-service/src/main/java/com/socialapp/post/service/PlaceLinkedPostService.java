package com.socialapp.post.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.moderation.ProfanityFilter;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostAuthorDisplayNameClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.dto.FanpageReviewReplyResponse;
import com.socialapp.post.dto.PlaceLinkedPostPayload;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class PlaceLinkedPostService {
    private final PlaceLinkedPostRepository posts;
    private final PostMediaClient media;
    private final PostAccountClient accounts;
    private final PostRelationshipClient relationships;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    @org.springframework.beans.factory.annotation.Autowired
    public PlaceLinkedPostService(PlaceLinkedPostRepository posts, PostMediaClient media, PostAccountClient accounts,
                                  PostRelationshipClient relationships, ObjectMapper mapper,
                                  PlatformTransactionManager transactionManager) {
        this(posts, media, accounts, relationships, mapper, Clock.systemUTC(),
                new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager is required")));
    }

    public PlaceLinkedPostService(PlaceLinkedPostRepository posts, PostMediaClient media, PostAccountClient accounts,
                                  PostRelationshipClient relationships, ObjectMapper mapper, Clock clock,
                                  TransactionTemplate transactionTemplate) {
        this.posts = posts;
        this.media = media;
        this.accounts = accounts;
        this.relationships = relationships;
        this.mapper = mapper;
        this.clock = clock;
        this.access = new PlaceLinkedPostAccess(relationships);
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate, "transactionTemplate is required");
    }

    // Setter injection keeps the existing constructors (and their callers) unchanged.
    private PlaceLinkedPostAccess access;
    private PostAuthorDisplayNameClient authorDisplayNames;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAccess(PlaceLinkedPostAccess access) { this.access = access; }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAuthorDisplayNames(PostAuthorDisplayNameClient authorDisplayNames) {
        this.authorDisplayNames = authorDisplayNames;
    }

    Map<String, String> resolveDisplayNames(java.util.Collection<String> authorIds) {
        if (authorDisplayNames == null || authorIds == null || authorIds.isEmpty()) {
            return Map.of();
        }
        List<String> distinct = authorIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        try {
            Map<String, String> fetched = authorDisplayNames.getDisplayNames(String.join(",", distinct));
            if (fetched == null || fetched.isEmpty()) {
                return Map.of();
            }
            var clean = new LinkedHashMap<String, String>();
            for (var entry : fetched.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isBlank()) {
                    clean.put(entry.getKey(), entry.getValue().trim());
                }
            }
            return clean;
        } catch (RuntimeException ex) {
            return Map.of();
        }
    }

    public JsonNode create(JsonNode body, String key) {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) fail(401, "UNAUTHENTICATED", "Authentication required");
        PlaceLinkedPostPayload.validationError(body).ifPresent(code -> fail(422, code, "Invalid place-linked Post payload"));
        if (key == null || key.isBlank() || key.length() > 128) fail(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");

        // 1. External dependencies verification OUTSIDE of database transaction (TD-POST-01)
        var account = AccountVerification.fetch(accounts, actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
            fail(403, "PERMISSION_DENIED", "Account is not active");
        }
        String hash = hash(canonical(body));
        var prior = posts.replay(actor, key);
        if (prior.isPresent()) {
            if (!hash.equals(prior.get().get("request_hash"))) fail(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another payload");
            return parse((String) prior.get().get("body"));
        }

        String content = body.path("content").asText(null);
        if (ProfanityFilter.containsProfanity(content)) fail(422, "INVALID_POST_PAYLOAD", "Content violates community guidelines");
        List<String> urls = mediaUrls(actor, body.path("mediaIds"));

        // 2. Database persistence & lock INSIDE scoped transaction
        return transactionTemplate.execute(txStatus -> {
            posts.lock("create-post:" + actor + ":" + key);
            var replay = posts.replay(actor, key);
            if (replay.isPresent()) {
                if (!hash.equals(replay.get().get("request_hash"))) fail(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another payload");
                return parse((String) replay.get().get("body"));
            }

            boolean review = "REVIEW".equals(body.path("postType").textValue());
            boolean pending = body.has("placeProposalId");
            String category;
            String place = pending ? null : body.get("placeId").textValue();
            if (pending) {
                var proposal = posts.proposal(body.get("placeProposalId").textValue())
                        .orElseThrow(() -> new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Proposal not found"));
                if (!actor.equals(proposal.get("proposer_id"))) fail(403, "PERMISSION_DENIED", "Proposal belongs to another user");
                if (!"PENDING".equals(proposal.get("status"))) fail(409, "PROPOSAL_ALREADY_DECIDED", "Proposal is no longer pending");
                category = (String) proposal.get("primary_category_id");
            } else {
                var target = posts.place(place)
                        .orElseThrow(() -> new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found"));
                if (!"ACTIVE".equals(target.get("record_status"))) fail(404, "PLACE_NOT_FOUND", "Place not found");
                String bizStatus = (String) target.get("business_status");
                if (!"ACTIVE".equals(bizStatus) && !("TEMPORARILY_CLOSED".equals(bizStatus) && !review)) {
                    throw new PostPayloadFailure(409, "PLACE_CLOSED", "Place does not allow this Post type", Map.of("businessStatus", bizStatus));
                }
                category = (String) target.get("primary_category_id");
                if (review) {
                    posts.lock("review:" + actor + ":" + place);
                    posts.lastReview(actor, place).ifPresent(last -> {
                        Instant retryAt = last.plus(Duration.ofDays(30));
                        if (clock.instant().isBefore(retryAt)) {
                            throw new PostPayloadFailure(409, "REVIEW_COOLDOWN", "A REVIEW requires 30 days between publications", Map.of("retryAt", retryAt.toString()));
                        }
                    });
                }
            }
            String proposalId = pending ? body.get("placeProposalId").textValue() : null;
            for (JsonNode answer : body.path("review").path("attributes")) {
                String attrId = answer.get("attributeId").textValue();
                boolean allowed = pending
                        ? (posts.attributeAllowedForProposal(proposalId, attrId) || posts.attributeAllowed(category, attrId))
                        : (posts.attributeAllowedForPlace(place, attrId) || posts.attributeAllowed(category, attrId));
                if (!allowed) {
                    fail(422, "INVALID_ATTRIBUTE", "Attribute does not belong to the Place categories");
                }
            }
            String id = UUID.randomUUID().toString();
            Instant now = clock.instant();
            posts.insert(id, actor, body, urls, now);
            if (review && !pending) {
                posts.recalculateAttributeSummary(place);
            }
            var result = new LinkedHashMap<String, Object>();
            result.put("postId", id);
            result.put("postType", body.get("postType").textValue());
            result.put(pending ? "placeProposalId" : "placeId", body.get(pending ? "placeProposalId" : "placeId").textValue());
            result.put("visibility", body.get("visibility").textValue());
            result.put("publishStatus", pending ? "PENDING_PLACE" : "PUBLISHED");
            result.put("editCount", 0);
            result.put("version", 1);
            JsonNode json = mapper.valueToTree(result);
            posts.remember(actor, key, hash, json.toString());
            if (!pending) posts.enqueue(id, serialize(new PostCreatedEvent(id, actor, null, null, body.get("visibility").textValue(), now)));
            return json;
        });
    }

    /** Direct read without remote display-name lookup, safe to invoke inside a DB transaction. */
    Optional<JsonNode> readWithoutDisplayNames(String id, String viewer) {
        return posts.find(id).map(row -> {
            boolean owner = row.get("author_id").equals(viewer);
            String status = (String) row.get("publish_status");
            if (!"PUBLISHED".equals(status)) {
                if (!owner || "DELETED".equals(status)) fail(404, "RESOURCE_NOT_FOUND", "Post not found");
                return mapper.valueToTree(ownerState(row));
            }
            PlaceLinkedPostAccess.Mode mode = access.resolve(row, viewer, null);
            return projectPublished(id, row, viewer, null, mode, owner, Map.of());
        });
    }

    public Optional<JsonNode> read(String id, String viewer) {
        return read(id, viewer, null);
    }

    /** Direct read; {@code actingFanpageId} selects the verified Official Fanpage read context (no interactions). */
    public Optional<JsonNode> read(String id, String viewer, String actingFanpageId) {
        // A guest or an empty Fanpage id is refused before the lookup, so the status never depends on the post.
        if (actingFanpageId != null) access.requireFanpageCaller(actingFanpageId, viewer);
        return posts.find(id).map(row -> {
            boolean owner = row.get("author_id").equals(viewer);
            String status = (String) row.get("publish_status");
            if (!"PUBLISHED".equals(status)) {
                if (!owner || "DELETED".equals(status)) fail(404, "RESOURCE_NOT_FOUND", "Post not found");
                return mapper.valueToTree(ownerState(row));
            }
            PlaceLinkedPostAccess.Mode mode = access.resolve(row, viewer, actingFanpageId);
            String authorId = (String) row.get("author_id");
            Map<String, String> names = resolveDisplayNames(authorId == null ? List.of() : List.of(authorId));
            return projectPublished(id, row, viewer, actingFanpageId, mode, owner, names);
        });
    }

    /**
     * List read reusing the caller's memoized relationship lookup and already-verified Fanpage context,
     * avoiding duplicate user-service and fanpage-service Feign calls per Post on the page.
     */
    Optional<JsonNode> readInVerifiedContext(String id, String viewer, String actingFanpageId,
                                             java.util.function.Function<String, PostRelationshipClient.Relationship> lookup) {
        return readInVerifiedContext(id, viewer, actingFanpageId, lookup, Map.of());
    }

    Optional<JsonNode> readInVerifiedContext(String id, String viewer, String actingFanpageId,
                                             java.util.function.Function<String, PostRelationshipClient.Relationship> lookup,
                                             Map<String, String> displayNames) {
        if (actingFanpageId != null) access.requireFanpageCaller(actingFanpageId, viewer);
        return posts.find(id).map(row -> {
            boolean owner = row.get("author_id").equals(viewer);
            String status = (String) row.get("publish_status");
            if (!"PUBLISHED".equals(status)) {
                if (!owner || "DELETED".equals(status)) fail(404, "RESOURCE_NOT_FOUND", "Post not found");
                return mapper.valueToTree(ownerState(row));
            }
            PlaceLinkedPostAccess.Mode mode = access.resolveInVerifiedContext(row, viewer, actingFanpageId != null, lookup);
            return projectPublished(id, row, viewer, actingFanpageId, mode, owner, displayNames);
        });
    }

    private JsonNode projectPublished(String id, Map<String, Object> row, String viewer, String actingFanpageId,
                                      PlaceLinkedPostAccess.Mode mode, boolean owner, Map<String, String> displayNames) {
        boolean fanpage = mode == PlaceLinkedPostAccess.Mode.FANPAGE;
        var result = new LinkedHashMap<String, Object>();
        result.put("postId", id);
        result.put("postType", row.get("post_type"));
        result.put("visibility", row.get("privacy"));
        result.put("placeId", row.get("place_id"));
        result.put("publishStatus", "PUBLISHED");
        result.put("publishedAt", ((java.sql.Timestamp) row.get("published_at")).toInstant().toString());
        result.put("editCount", row.get("effective_edits"));
        result.put("version", row.get("effective_version"));
        result.put("accessMode", "FULL");
        String authorId = (String) row.get("author_id");
        var author = new LinkedHashMap<String, Object>();
        author.put("id", authorId);
        String displayName = (displayNames != null && authorId != null) ? displayNames.get(authorId) : null;
        if (displayName != null && !displayName.isBlank()) {
            author.put("displayName", displayName);
        }
        result.put("author", author);
        if (row.get("content") != null) result.put("content", row.get("content"));
        result.put("mediaUrls", posts.mediaUrls(id));
        boolean authenticated = viewer != null && !viewer.isBlank();
        boolean placeInteractive = authenticated && posts.interactive((String) row.get("place_id"));
        boolean interactive = !fanpage && placeInteractive;
        boolean isReview = "REVIEW".equals(row.get("post_type"));
        boolean canFanpageReply = actingFanpageId != null
                && (fanpage || mode == PlaceLinkedPostAccess.Mode.OWNER)
                && placeInteractive && isReview;
        var permissions = new LinkedHashMap<String, Object>();
        permissions.put("canViewAuthor", true);
        permissions.put("canReact", interactive);
        permissions.put("canComment", interactive);
        permissions.put("canRate", interactive && !owner && isReview);
        permissions.put("canFanpageReply", canFanpageReply);
        result.put("permissions", permissions);
        if (isReview) {
            result.put("review", Map.of("authorScore", row.get("author_score"), "attributes", posts.attributes(id)));
            List<FanpageReviewReplyResponse> replies = posts.fanpageReplies(id);
            result.put("fanpageReplies", toReplyMaps(replies));
        }
        return mapper.valueToTree(result);
    }

    public Map<String, List<FanpageReviewReplyResponse>> fanpageRepliesByReviewIds(List<String> reviewIds) {
        Map<String, List<FanpageReviewReplyResponse>> found = posts.fanpageRepliesByReviewIds(reviewIds);
        return found == null ? Map.of() : found;
    }

    public static List<Map<String, Object>> toReplyMaps(List<FanpageReviewReplyResponse> replies) {
        if (replies == null || replies.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>(replies.size());
        for (FanpageReviewReplyResponse reply : replies) {
            var item = new LinkedHashMap<String, Object>();
            item.put("id", reply.id());
            item.put("reviewId", reply.reviewId());
            item.put("placeId", reply.placeId());
            item.put("fanpageId", reply.fanpageId());
            item.put("fanpageName", reply.fanpageName());
            item.put("official", reply.official());
            item.put("content", reply.content());
            item.put("createdAt", reply.createdAt() != null ? reply.createdAt().toString() : null);
            item.put("updatedAt", reply.updatedAt() != null ? reply.updatedAt().toString() : null);
            list.add(item);
        }
        return list;
    }

    public boolean isTyped(String id) {
        return posts.isTyped(id);
    }

    public String postType(String id) {
        return posts.postType(id).orElse(null);
    }

    public Optional<String> postAuthor(String id) {
        return posts.postAuthor(id);
    }

    /** True when {@code actor} is the author of a non-deleted typed post, or may read a PUBLISHED typed post. */
    public boolean canActorReadTypedPost(String id, String actor) {
        return posts.find(id).map(row -> {
            String status = (String) row.get("publish_status");
            if ("DELETED".equals(status)) {
                return false;
            }
            if (actor != null && !actor.isBlank() && actor.equals(row.get("author_id"))) {
                return true;
            }
            if (!"PUBLISHED".equals(status)) {
                return false;
            }
            if (actor == null || actor.isBlank()) {
                return "PUBLIC".equals(row.get("privacy"));
            }
            return mayRead(row, actor);
        }).orElse(false);
    }

    @Transactional
    public JsonNode update(String id, JsonNode body, String key) {
        String type = postType(id);
        if ("REVIEW".equals(type)) {
            return updateReview(id, body, key);
        }
        if ("SHARE".equals(type)) {
            return updateShare(id, body, key);
        }
        fail(409, "USE_TYPED_PATCH", "Place-linked Posts must be updated through their typed PATCH endpoint");
        return null;
    }

    @Transactional
    public JsonNode updateReview(String id, JsonNode body, String key) {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) fail(401, "UNAUTHENTICATED", "Authentication required");
        if (key == null || key.isBlank() || key.length() > 128) fail(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");

        var account = AccountVerification.fetch(accounts, actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
            fail(403, "PERMISSION_DENIED", "Account is not active");
        }

        String hash = hash(id + ":" + canonical(body));
        posts.lock("update-review:" + actor + ":" + key);
        var replay = posts.replay(actor, "UPDATE_POST", key);
        if (replay.isPresent()) {
            if (!hash.equals(replay.get().get("request_hash"))) fail(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another payload or review");
            return parse((String) replay.get().get("body"));
        }

        var row = posts.findForUpdate(id)
                .orElseThrow(() -> new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Review not found"));
        String postType = (String) row.get("post_type");
        if (!"REVIEW".equals(postType)) fail(404, "RESOURCE_NOT_FOUND", "Review not found");

        String status = (String) row.get("publish_status");
        if ("DELETED".equals(status)) fail(404, "RESOURCE_NOT_FOUND", "Review not found");
        if (!actor.equals(row.get("author_id"))) {
            // Only someone who may read the PUBLISHED review learns it exists; anyone else gets uniform 404 (#230).
            if ("PUBLISHED".equals(status) && mayRead(row, actor)) {
                fail(403, "PERMISSION_DENIED", "You cannot edit another user's review");
            }
            fail(404, "RESOURCE_NOT_FOUND", "Review not found");
        }
        if (!"PUBLISHED".equals(status)) fail(409, "INVALID_POST_STATE", "Cannot edit review in status " + status);

        String placeId = (String) row.get("place_id");
        var target = posts.place(placeId)
                .orElseThrow(() -> new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found"));
        if (!"ACTIVE".equals(target.get("record_status"))) fail(404, "PLACE_NOT_FOUND", "Place not found");
        String businessStatus = (String) target.get("business_status");
        if (!"ACTIVE".equals(businessStatus)) {
            throw new PostPayloadFailure(409, "PLACE_CLOSED", "Place does not allow review updates", Map.of("businessStatus", businessStatus));
        }
        String category = (String) target.get("primary_category_id");

        String currentVisibility = (String) row.get("privacy");
        String currentProposalId = (String) row.get("place_proposal_id");
        PlaceLinkedPostPayload.validationReviewPatchError(body, postType, placeId, currentProposalId, currentVisibility)
                .ifPresent(code -> {
                    if ("IMMUTABLE_FIELD".equals(code)) fail(422, "IMMUTABLE_FIELD", "Field cannot be changed after publication");
                    fail(422, code, "Invalid review update payload");
                });

        int currentEditCount = ((Number) row.get("effective_edits")).intValue();
        long currentReviewVersion = ((Number) row.get("review_version")).longValue();

        if (body.has("expectedVersion")) {
            long expectedVer = body.get("expectedVersion").longValue();
            if (expectedVer != currentReviewVersion) {
                throw new PostPayloadFailure(409, "CONCURRENT_MODIFICATION", "Review was modified concurrently",
                        Map.of("currentVersion", currentReviewVersion, "editCount", currentEditCount));
            }
        }

        if (currentEditCount >= 2) {
            throw new PostPayloadFailure(409, "REVIEW_EDIT_LIMIT_REACHED", "Maximum 2 edits allowed per review",
                    Map.of("currentVersion", currentReviewVersion, "editCount", currentEditCount));
        }

        boolean hasContent = body.has("content");
        String currentContent = (String) row.get("content");
        String newContent = hasContent ? body.get("content").textValue() : currentContent;
        if (hasContent && ProfanityFilter.containsProfanity(newContent)) {
            fail(422, "INVALID_POST_PAYLOAD", "Content violates community guidelines");
        }
        boolean contentChanged = hasContent && !java.util.Objects.equals(newContent, currentContent);

        JsonNode reviewNode = body.path("review");
        JsonNode scoreNode = body.has("authorScore") ? body.get("authorScore") : reviewNode.path("authorScore");
        boolean hasScore = !scoreNode.isMissingNode();
        int currentScore = ((Number) row.get("author_score")).intValue();
        int newScore = hasScore ? scoreNode.intValue() : currentScore;
        boolean scoreChanged = hasScore && newScore != currentScore;

        JsonNode attrNode = body.has("attributes") ? body.get("attributes") : reviewNode.path("attributes");
        boolean hasAttributes = !attrNode.isMissingNode();
        List<Map<String, Object>> currentAttributes = posts.attributes(id);
        List<Map<String, Object>> newAttributes;
        boolean attributesChanged;
        if (hasAttributes) {
            newAttributes = new ArrayList<>();
            for (JsonNode ans : attrNode) {
                String attrId = ans.get("attributeId").textValue();
                if (!posts.attributeAllowedForPlace(placeId, attrId) && !posts.attributeAllowed(category, attrId)) {
                    fail(422, "INVALID_ATTRIBUTE", "Attribute does not belong to the Place categories");
                }
                newAttributes.add(Map.of("attributeId", attrId, "score", ans.get("score").intValue()));
            }
            newAttributes.sort(java.util.Comparator.comparing(m -> (String) m.get("attributeId")));
            attributesChanged = !currentAttributes.equals(newAttributes);
        } else {
            newAttributes = currentAttributes;
            attributesChanged = false;
        }

        List<String> changedFields = new ArrayList<>();
        if (contentChanged) changedFields.add("content");
        if (scoreChanged) changedFields.add("authorScore");
        if (attributesChanged) changedFields.add("attributes");

        if (changedFields.isEmpty()) {
            var result = new LinkedHashMap<String, Object>();
            result.put("reviewId", id);
            result.put("postId", id);
            result.put("editCount", currentEditCount);
            result.put("remainingEdits", 2 - currentEditCount);
            result.put("version", (int) currentReviewVersion);
            result.put("ratingRecalculation", "NOT_NEEDED");
            JsonNode json = mapper.valueToTree(result);
            posts.remember(actor, "UPDATE_POST", key, hash, 200, json.toString());
            return json;
        }

        Instant now = clock.instant();
        int updated = posts.updateReviewData(id, newScore, currentReviewVersion);
        if (updated == 0) {
            int latestEdits = posts.reviewEditCount(id);
            long latestVer = posts.reviewVersion(id);
            if (latestEdits >= 2) {
                throw new PostPayloadFailure(409, "REVIEW_EDIT_LIMIT_REACHED", "Maximum 2 edits allowed per review",
                        Map.of("currentVersion", latestVer, "editCount", latestEdits));
            }
            throw new PostPayloadFailure(409, "CONCURRENT_MODIFICATION", "Review was modified concurrently",
                    Map.of("currentVersion", latestVer, "editCount", latestEdits));
        }

        posts.recordRevision(id, currentEditCount + 1, String.join(",", changedFields), actor, now);
        if (contentChanged) posts.updatePostContent(id, newContent, now);
        if (attributesChanged) {
            posts.updateReviewAttributes(id, newAttributes);
            posts.recalculateAttributeSummary(placeId);
        }

        var result = new LinkedHashMap<String, Object>();
        result.put("reviewId", id);
        result.put("postId", id);
        result.put("editCount", currentEditCount + 1);
        result.put("remainingEdits", 2 - (currentEditCount + 1));
        result.put("version", (int) (currentReviewVersion + 1));
        result.put("ratingRecalculation", "NOT_NEEDED");
        JsonNode json = mapper.valueToTree(result);
        posts.remember(actor, "UPDATE_POST", key, hash, 200, json.toString());
        return json;
    }

    static final int SHARE_EDIT_LIMIT = 2;

    /**
     * SE214-63: a PUBLISHED SHARE has at most two edits in total, shared between content and media. A save that
     * changes both counts once; a save with no effective change counts zero. Replays with the same Idempotency-Key
     * return the stored response, and the counter is consumed by a single guarded UPDATE under a row lock.
     */
    @Transactional
    public JsonNode updateShare(String id, JsonNode body, String key) {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) fail(401, "UNAUTHENTICATED", "Authentication required");
        if (key == null || key.isBlank() || key.length() > 128) fail(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");
        PlaceLinkedPostPayload.validationSharePatchError(body)
                .ifPresent(code -> fail(422, code, "Invalid share update payload"));

        var account = AccountVerification.fetch(accounts, actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
            fail(403, "PERMISSION_DENIED", "Account is not active");
        }

        // The target id is part of the fingerprint so one key cannot be replayed against another SHARE.
        String hash = hash(id + "\n" + canonical(body));
        posts.lock("update-share:" + actor + ":" + key);
        var replay = posts.replay(actor, "UPDATE_SHARE", key);
        if (replay.isPresent()) {
            if (!hash.equals(replay.get().get("request_hash"))) fail(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another payload");
            return parse((String) replay.get().get("body"));
        }

        var row = posts.findForUpdate(id)
                .orElseThrow(() -> new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Share not found"));
        if (!"SHARE".equals(row.get("post_type"))) fail(404, "RESOURCE_NOT_FOUND", "Share not found");
        String status = (String) row.get("publish_status");
        // PB-02: only a PUBLISHED SHARE is editable and its error enum has no state code, so an unpublished
        // (pending/discarded/deleted) SHARE is reported as "no editable SHARE with this id" to everyone.
        if (!"PUBLISHED".equals(status)) fail(404, "RESOURCE_NOT_FOUND", "Published share not found");
        if (!actor.equals(row.get("author_id"))) {
            // Only someone who may read the SHARE learns it exists; anyone else gets the same 404 as GET /api/posts/{id}.
            if (mayRead(row, actor)) fail(403, "PERMISSION_DENIED", "You cannot edit another user's share");
            fail(404, "RESOURCE_NOT_FOUND", "Share not found");
        }

        int currentEditCount = ((Number) row.get("edit_count")).intValue();
        long currentVersion = ((Number) row.get("version")).longValue();
        if (body.get("expectedVersion").longValue() != currentVersion) {
            throw new PostPayloadFailure(409, "CONCURRENT_MODIFICATION", "Share was modified concurrently",
                    Map.of("currentVersion", currentVersion, "editCount", currentEditCount));
        }

        // PB-02: check the Place before writing. Read it without a lock here: the media-service calls below can be
        // slow and must not hold the Place row against create()/updateReview(). It is re-read under lock just
        // before the write.
        String placeId = (String) row.get("place_id");
        requireSharePlace(posts.placeSnapshot(placeId));

        String currentContent = (String) row.get("content");
        String newContent = body.has("content") ? body.get("content").textValue() : currentContent;
        if (body.has("content") && ProfanityFilter.containsProfanity(newContent)) {
            fail(422, "INVALID_POST_PAYLOAD", "Content violates community guidelines");
        }
        boolean contentChanged = !java.util.Objects.equals(newContent, currentContent);

        List<String> currentMedia = posts.mediaUrls(id);
        List<String> newMedia = body.has("mediaIds") ? mediaUrls(actor, body.get("mediaIds")) : currentMedia;
        // post_media_urls stores no position, so only the set of media counts as a change, never a reordering.
        boolean mediaChanged = !java.util.Set.copyOf(currentMedia).equals(java.util.Set.copyOf(newMedia));

        if ((newContent == null || newContent.isBlank()) && newMedia.isEmpty()) {
            fail(422, "INVALID_POST_PAYLOAD", "Post must have content or media");
        }

        if (!contentChanged && !mediaChanged) {
            JsonNode json = shareResult(id, currentEditCount, currentVersion, currentContent, currentMedia);
            posts.remember(actor, "UPDATE_SHARE", key, hash, 200, json.toString());
            return json;
        }

        if (currentEditCount >= SHARE_EDIT_LIMIT) throw shareLimitReached(currentEditCount, currentVersion);

        requireSharePlace(posts.place(placeId)); // short exclusive lock, only for the write itself
        int updated = posts.updateShare(id, newContent, currentVersion, clock.instant());
        if (updated == 0) {
            var latest = posts.shareEditState(id)
                    .orElseThrow(() -> new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Share not found"));
            int latestEdits = ((Number) latest.get("edit_count")).intValue();
            long latestVersion = ((Number) latest.get("version")).longValue();
            if (latestEdits >= SHARE_EDIT_LIMIT) throw shareLimitReached(latestEdits, latestVersion);
            throw new PostPayloadFailure(409, "CONCURRENT_MODIFICATION", "Share was modified concurrently",
                    Map.of("currentVersion", latestVersion, "editCount", latestEdits));
        }
        if (mediaChanged) posts.updatePostMedia(id, newMedia);

        JsonNode json = shareResult(id, currentEditCount + 1, currentVersion + 1, newContent, newMedia);
        posts.remember(actor, "UPDATE_SHARE", key, hash, 200, json.toString());
        return json;
    }

    private JsonNode shareResult(String id, int editCount, long version, String content, List<String> mediaUrls) {
        var result = new LinkedHashMap<String, Object>();
        result.put("postId", id);
        result.put("postType", "SHARE");
        result.put("editCount", editCount);
        result.put("remainingEdits", Math.max(0, SHARE_EDIT_LIMIT - editCount));
        result.put("version", version);
        if (content != null) result.put("content", content);
        result.put("mediaUrls", mediaUrls);
        // Round-trip through JSON so the first response is node-for-node equal to an idempotent replay.
        return parse(serialize(result));
    }

    /** Same rule as read(): a signed-in non-owner reads a PUBLIC post, or a FRIENDS post only as a friend, and never when blocked. */
    private boolean mayRead(Map<String, Object> row, String viewer) {
        PostRelationshipClient.Relationship relationship;
        try {
            relationship = relationships.get((String) row.get("author_id"), viewer);
        } catch (PostPayloadFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the relationship right now, please retry");
        }
        if (relationship == null) {
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the relationship right now, please retry");
        }
        if (relationship.blocked()) return false;
        return "PUBLIC".equals(row.get("privacy")) || relationship.friends();
    }

    /** TEMPORARILY_CLOSED still accepts SHARE edits (as on create); PERMANENTLY_CLOSED/RELOCATED block them. */
    private void requireSharePlace(Optional<Map<String, Object>> place) {
        var target = place.orElseThrow(() -> new PostPayloadFailure(404, "PLACE_NOT_FOUND", "Place not found"));
        if (!"ACTIVE".equals(target.get("record_status"))) fail(404, "PLACE_NOT_FOUND", "Place not found");
        String businessStatus = (String) target.get("business_status");
        if (!"ACTIVE".equals(businessStatus) && !"TEMPORARILY_CLOSED".equals(businessStatus)) {
            throw new PostPayloadFailure(409, "PLACE_CLOSED", "Place does not allow share updates", Map.of("businessStatus", businessStatus));
        }
    }

    private static PostPayloadFailure shareLimitReached(int editCount, long version) {
        return new PostPayloadFailure(409, "SHARE_EDIT_LIMIT_REACHED", "Maximum 2 edits allowed per share",
                Map.of("editCount", editCount, "currentVersion", version));
    }

    /** Resolves media ids to URLs with the same ownership and content-type rules as create(). */
    private List<String> mediaUrls(String actor, JsonNode ids) {
        List<String> urls = new ArrayList<>();
        for (JsonNode mediaId : ids) {
            com.socialapp.common.dto.ApiResponse<PostMediaClient.Media> response;
            try {
                response = media.get(mediaId.textValue());
            } catch (PostPayloadFailure failure) {
                throw failure;
            } catch (RuntimeException failure) {
                var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
                for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
                    if (cause instanceof feign.FeignException feign && feign.status() == 404) {
                        throw new PostPayloadFailure(422, "INVALID_POST_PAYLOAD", "Media not found");
                    }
                }
                throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify media right now, please retry");
            }
            if (response == null || !response.success() || response.data() == null) fail(422, "INVALID_POST_PAYLOAD", "Media not found");
            var file = response.data();
            if (!actor.equals(file.ownerId())) fail(403, "PERMISSION_DENIED", "Media belongs to another user");
            if (!mediaId.textValue().equals(file.id()) || file.url() == null || file.url().isBlank()
                    || file.contentType() == null || !(file.contentType().startsWith("image/") || file.contentType().startsWith("video/"))) {
                fail(422, "INVALID_POST_PAYLOAD", "Invalid Post media");
            }
            urls.add(file.url());
        }
        return urls;
    }

    private Map<String, Object> ownerState(Map<String, Object> row) {
        return Map.of("postId", row.get("id"), "postType", row.get("post_type"), "visibility", row.get("privacy"),
                row.get("place_id") == null ? "placeProposalId" : "placeId",
                row.get("place_id") == null ? row.get("place_proposal_id") : row.get("place_id"),
                "publishStatus", row.get("publish_status"), "editCount", row.get("effective_edits"),
                "version", row.get("version"), "accessMode", "OWNER_STATE");
    }

    private String serialize(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException failure) { throw new IllegalStateException("Cannot serialize Post", failure); }
    }

    private JsonNode parse(String json) {
        try { return mapper.readTree(json); }
        catch (JsonProcessingException failure) { throw new IllegalStateException("Invalid stored Post response", failure); }
    }

    private String canonical(JsonNode node) {
        if (node.isObject()) {
            var sorted = new java.util.TreeMap<String, JsonNode>();
            node.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), entry.getValue()));
            var result = mapper.createObjectNode();
            sorted.forEach((key, value) -> result.set(key, parse(canonical(value))));
            return result.toString();
        }
        if (node.isArray()) {
            var result = mapper.createArrayNode();
            node.forEach(value -> result.add(parse(canonical(value))));
            return result.toString();
        }
        return node.toString();
    }

    private String hash(String json) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }

    private static void fail(int status, String code, String message) { throw new PostPayloadFailure(status, code, message); }
}
