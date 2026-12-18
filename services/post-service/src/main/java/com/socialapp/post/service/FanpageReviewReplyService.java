package com.socialapp.post.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.moderation.ProfanityFilter;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.dto.FanpageReviewReplyResponse;
import com.socialapp.post.repository.FanpageReviewReplyRepository;
import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * SE214-42 (SRS BR-10, BR-17, BR-37, AT-34): Official Fanpage replies to Place REVIEW posts.
 *
 * <ul>
 *   <li>Only a current manager (OWNER/ADMIN/EDITOR) of the verified Official Fanpage for the
 *       REVIEW's exact {@code placeId} may post a reply (verified fail-closed via fanpage-service).</li>
 *   <li>Enforces Place closure policy (BR-37, AT-49): {@code PERMANENTLY_CLOSED}/{@code RELOCATED}
 *       Places reject new replies with {@code 409 PLACE_CLOSED}.</li>
 *   <li>Enforces bidirectional Block (fail-closed) and {@code Idempotency-Key} deduplication.</li>
 *   <li>Public reply projection contains zero review-author identity or responder private metadata.</li>
 * </ul>
 */
@Slf4j
@Service
public class FanpageReviewReplyService {

    private static final int MAX_CONTENT_LENGTH = 2000;
    private static final Set<String> ALLOWED_FIELDS = Set.of("fanpageId", "content");

    private final FanpageReviewReplyRepository replies;
    private final FanpageAuthorizationClient fanpages;
    private final PostAccountClient accounts;
    private final PostRelationshipClient relationships;
    private final ObjectMapper mapper;
    private final Clock clock;

    @Autowired
    public FanpageReviewReplyService(
            FanpageReviewReplyRepository replies,
            FanpageAuthorizationClient fanpages,
            PostAccountClient accounts,
            PostRelationshipClient relationships,
            ObjectMapper mapper) {
        this(replies, fanpages, accounts, relationships, mapper, Clock.systemUTC());
    }

    public FanpageReviewReplyService(
            FanpageReviewReplyRepository replies,
            FanpageAuthorizationClient fanpages,
            PostAccountClient accounts,
            PostRelationshipClient relationships,
            ObjectMapper mapper,
            Clock clock) {
        this.replies = replies;
        this.fanpages = fanpages;
        this.accounts = accounts;
        this.relationships = relationships;
        this.mapper = (mapper == null ? new ObjectMapper() : mapper.copy())
                .findAndRegisterModules()
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.clock = clock;
    }

    @Transactional
    public FanpageReviewReplyResponse createReply(
            String reviewId,
            String rawBody,
            String idempotencyKey,
            String fanpageHeader,
            String actingFanpageId) {
        String actor = CurrentUserContext.getUserId();
        if (blank(actor)) {
            fail(401, "UNAUTHENTICATED", "Authentication required");
        }
        if (blank(idempotencyKey) || idempotencyKey.length() > 128) {
            fail(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");
        }
        JsonNode body = parseJson(rawBody);
        if (!body.isObject()) {
            fail(400, "BAD_REQUEST", "Expected a JSON object");
        }
        body.fieldNames().forEachRemaining(field -> {
            if (!ALLOWED_FIELDS.contains(field)) {
                fail(400, "BAD_REQUEST", "Unsupported field: " + field);
            }
        });

        String bodyFanpageId = null;
        if (body.has("fanpageId") && !body.get("fanpageId").isNull()) {
            if (!body.get("fanpageId").isTextual()) {
                fail(400, "BAD_REQUEST", "fanpageId must be a string");
            }
            bodyFanpageId = trimToNull(body.get("fanpageId").asText());
        }
        String fanpageId = resolveFanpageId(bodyFanpageId, fanpageHeader, actingFanpageId);
        if (fanpageId == null) {
            fail(403, "PERMISSION_DENIED",
                    "Only the verified Official Fanpage of this Place branch may reply to a REVIEW");
        }

        JsonNode contentNode = body.get("content");
        if (contentNode == null || !contentNode.isTextual() || contentNode.asText().isBlank()) {
            throw new PostPayloadFailure(422, "VALIDATION_ERROR", "Reply content must not be blank",
                    Map.of("fieldErrors", Map.of("content", "Reply content is required")));
        }
        String content = contentNode.asText().trim();
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new PostPayloadFailure(422, "VALIDATION_ERROR",
                    "Reply content must not exceed " + MAX_CONTENT_LENGTH + " characters",
                    Map.of("fieldErrors", Map.of("content", "Maximum " + MAX_CONTENT_LENGTH + " characters")));
        }
        if (ProfanityFilter.containsProfanity(content)) {
            throw new PostPayloadFailure(422, "VALIDATION_ERROR",
                    "Reply content violates community guidelines",
                    Map.of("fieldErrors", Map.of("content", "Content violates community guidelines")));
        }

        if (accounts != null) {
            var account = AccountVerification.fetch(accounts, actor);
            if (account == null || !account.success() || account.data() == null
                    || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())) {
                fail(403, "PERMISSION_DENIED", "Account is not active");
            }
        }

        String operation = "fanpage-reply:" + reviewId;
        String payloadHash = sha256(fanpageId + "\n" + content);
        replies.lock("fanpage-reply:" + actor + ":" + idempotencyKey);
        var replay = replies.replay(actor, operation, idempotencyKey);
        if (replay.isPresent()) {
            if (!payloadHash.equals(replay.get().get("request_hash"))) {
                fail(409, "IDEMPOTENCY_KEY_REUSED", "Idempotency-Key was already used with a different payload");
            }
            return deserialize((String) replay.get().get("body"));
        }

        Map<String, Object> review = replies.findReviewWithPlace(reviewId)
                .filter(row -> "PUBLISHED".equals(row.get("publish_status")) && row.get("place_id") != null)
                .orElseThrow(() -> new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Review not found"));

        String placeId = (String) review.get("place_id");
        String reviewAuthorId = (String) review.get("author_id");

        // Fail-closed Official Fanpage authorization for this exact Place branch.
        FanpageAuthorizationClient.FanpagePlaceAccess access = resolvePlaceAccess(fanpageId, placeId, actor);
        if (access == null || !access.manager()) {
            fail(403, "PERMISSION_DENIED", "Caller does not manage this Fanpage");
        }
        if (!access.officialForPlace()) {
            fail(403, "PERMISSION_DENIED",
                    "Only the verified Official Fanpage of this exact Place branch may reply to this REVIEW");
        }

        // Bidirectional Block check (fail-closed) when responder != review author.
        if (!actor.equals(reviewAuthorId) && relationships != null) {
            PostRelationshipClient.Relationship rel = resolveRelationship(reviewAuthorId, actor);
            if (rel == null || rel.blocked()) {
                fail(403, "PERMISSION_DENIED", "Cannot reply to REVIEW due to a block between accounts");
            }
        }

        // Place closure check (BR-37, AT-49): ARCHIVED/MERGED -> 404 PLACE_NOT_FOUND; PERMANENTLY_CLOSED/RELOCATED -> 409 PLACE_CLOSED.
        String recordStatus = (String) review.get("record_status");
        if (recordStatus != null && !"ACTIVE".equals(recordStatus)) {
            fail(404, "PLACE_NOT_FOUND", "Place not found");
        }
        String businessStatus = (String) review.get("business_status");
        if (!allowsInteraction(businessStatus, recordStatus)) {
            String blockingStatus = businessStatus != null ? businessStatus : "PERMANENTLY_CLOSED";
            throw new PostPayloadFailure(409, "PLACE_CLOSED",
                    "Place is closed and does not accept new Fanpage replies",
                    Map.of("businessStatus", blockingStatus));
        }

        Instant now = clock.instant();
        String replyId = UUID.randomUUID().toString();
        String fanpageName = trimToNull(access.fanpageName());
        replies.insert(replyId, reviewId, placeId, fanpageId, fanpageName, actor, content, now);

        FanpageReviewReplyResponse response = new FanpageReviewReplyResponse(
                replyId,
                reviewId,
                placeId,
                fanpageId,
                fanpageName,
                true,
                content,
                now,
                now
        );

        replies.remember(actor, operation, idempotencyKey, 201, payloadHash, serialize(response));
        return response;
    }

    /**
     * Readable by everyone allowed to see the REVIEW at Place (Friend, Author, Official Fanpage,
     * and Outsider viewing an anonymous FRIENDS REVIEW at Place). Bidirectional Block hides it.
     * Response contains ONLY Official Fanpage public reply info — zero author identity/metadata.
     */
    @Transactional(readOnly = true)
    public List<FanpageReviewReplyResponse> listReplies(String reviewId, String viewerId) {
        String viewer = trimToNull(viewerId);
        Map<String, Object> review = replies.findReviewWithPlace(reviewId)
                .filter(row -> "PUBLISHED".equals(row.get("publish_status")) && row.get("place_id") != null)
                .orElseThrow(() -> new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Review not found"));

        String recordStatus = (String) review.get("record_status");
        if (recordStatus != null && !"ACTIVE".equals(recordStatus)) {
            fail(404, "PLACE_NOT_FOUND", "Place not found");
        }

        String authorId = (String) review.get("author_id");
        if (viewer != null && !viewer.equals(authorId) && relationships != null) {
            PostRelationshipClient.Relationship rel = resolveRelationship(authorId, viewer);
            if (rel == null || rel.blocked()) {
                fail(404, "RESOURCE_NOT_FOUND", "Review not found");
            }
        }
        return replies.listByReviewId(reviewId);
    }

    private static boolean allowsInteraction(String businessStatus, String recordStatus) {
        if (recordStatus != null && !"ACTIVE".equals(recordStatus)) {
            return false;
        }
        return "ACTIVE".equals(businessStatus) || "TEMPORARILY_CLOSED".equals(businessStatus);
    }

    private FanpageAuthorizationClient.FanpagePlaceAccess resolvePlaceAccess(
            String fanpageId, String placeId, String userId) {
        if (fanpages == null) {
            return null;
        }
        try {
            FanpageAuthorizationClient.FanpagePlaceAccess access = fanpages.getPlaceAccess(fanpageId, placeId, userId);
            if (access != null) {
                return access;
            }
            boolean official = fanpages.isOfficialFanpage(fanpageId, placeId);
            boolean manager = fanpages.canManagePosts(fanpageId, userId);
            return new FanpageAuthorizationClient.FanpagePlaceAccess(official, manager, null);
        } catch (RuntimeException ex) {
            var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
            for (Throwable cause = ex; cause != null && seen.add(cause); cause = cause.getCause()) {
                if (cause instanceof FeignException.NotFound || (cause instanceof FeignException feign && feign.status() == 404)) {
                    return null;
                }
            }
            log.warn("Failed to verify Official Fanpage place access ({}, {}, {}): {}",
                    fanpageId, placeId, userId, ex.getMessage());
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the Fanpage right now, please retry");
        }
    }

    private PostRelationshipClient.Relationship resolveRelationship(String authorId, String viewerId) {
        try {
            return relationships.get(authorId, viewerId);
        } catch (RuntimeException ex) {
            log.warn("Failed to resolve relationship for fanpage reply ({} -> {}); failing closed: {}",
                    authorId, viewerId, ex.getMessage());
            throw new PostPayloadFailure(503, "SERVICE_UNAVAILABLE", "Cannot verify the relationship right now, please retry");
        }
    }

    private static String resolveFanpageId(String fromBody, String fromHeader, String fromQuery) {
        String a = trimToNull(fromBody);
        String b = trimToNull(fromHeader);
        String c = trimToNull(fromQuery);
        String resolved = null;
        for (String candidate : new String[]{a, b, c}) {
            if (candidate != null) {
                if (resolved != null && !resolved.equals(candidate)) {
                    fail(400, "BAD_REQUEST", "Conflicting fanpageId / X-Fanpage-Id / actingFanpageId");
                }
                resolved = candidate;
            }
        }
        return resolved;
    }

    private JsonNode parseJson(String rawBody) {
        if (blank(rawBody)) {
            fail(400, "BAD_REQUEST", "Request body is required");
        }
        try {
            return mapper.readTree(rawBody);
        } catch (JsonProcessingException ex) {
            throw new PostPayloadFailure(400, "BAD_REQUEST", "Malformed JSON body");
        }
    }

    private String serialize(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize FanpageReviewReply", ex);
        }
    }

    private FanpageReviewReplyResponse deserialize(String json) {
        try {
            return mapper.readValue(json, FanpageReviewReplyResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid stored FanpageReviewReply", ex);
        }
    }

    private static String sha256(String input) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static void fail(int status, String code, String message) {
        throw new PostPayloadFailure(status, code, message);
    }
}
