package com.socialapp.post.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.repository.PlaceChangeRepository;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import feign.FeignException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class PlaceChangeService {
    private static final String MERGE = "PLACE_MERGE";
    private static final String RELOCATE = "PLACE_RELOCATE";

    private final PlaceChangeRepository changes;
    private final PlaceLinkedPostRepository posts;
    private final PlaceScoreRepository scores;
    private final PostAccountClient accounts;
    private final FanpageAuthorizationClient fanpages;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    public PlaceChangeService(PlaceChangeRepository changes, PlaceLinkedPostRepository posts,
                              PlaceScoreRepository scores, PostAccountClient accounts,
                              FanpageAuthorizationClient fanpages, ObjectMapper mapper,
                              PlatformTransactionManager transactions) {
        this(changes, posts, scores, accounts, fanpages, mapper, transactions, Clock.systemUTC());
    }

    PlaceChangeService(PlaceChangeRepository changes, PlaceLinkedPostRepository posts,
                       PlaceScoreRepository scores, PostAccountClient accounts,
                       FanpageAuthorizationClient fanpages, ObjectMapper mapper,
                       PlatformTransactionManager transactions, Clock clock) {
        this.changes = changes;
        this.posts = posts;
        this.scores = scores;
        this.accounts = accounts;
        this.fanpages = fanpages;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    public JsonNode merge(String sourceId, JsonNode body, String key) {
        String actor = requireAdmin();
        requireKey(key);
        MergeCommand command = mergeCommand(sourceId, body);
        if (command.sourceId().equals(command.targetId())) {
            throw failure(409, "INVALID_PLACE_MERGE", "Source and target Place must be different");
        }
        String hash = hash(MERGE, command);
        return transaction.execute(status -> {
            changes.lock("place-change:" + actor + ":" + MERGE + ":" + key);
            var replay = changes.replay(actor, MERGE, key);
            if (replay.isPresent()) return replay(actor, MERGE, hash, replay.get());

            var rows = changes.lockPlaces(command.sourceId(), command.targetId());
            Map<String, Object> source = byId(rows, command.sourceId());
            Map<String, Object> target = byId(rows, command.targetId());
            validateMergePlaces(source, target);
            if (!sameAddress(source.get("address"), target.get("address"))) {
                throw failure(409, "PLACE_ADDRESSES_DIFFER", "Places at different addresses cannot be merged");
            }

            Instant now = clock.instant();
            Map<String, Object> moved = changes.mergeReferences(command.sourceId(), command.targetId(), now);
            changes.clearRatingSummary(command.sourceId());
            var score = com.socialapp.post.service.ReviewScoring.placeScore(
                    scores.publishedReviews(List.of(command.targetId())).getOrDefault(command.targetId(), List.of()));
            changes.ratingSummary(command.targetId(), score.rating(), score.reviewCount());
            posts.recalculateAttributeSummary(command.sourceId());
            posts.recalculateAttributeSummary(command.targetId());

            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("source", snapshot(source));
            metadata.put("target", snapshot(target));
            metadata.put("moved", moved);
            metadata.put("officialFanpageTransferRequested", true);
            changes.audit(actor, "MERGE", command.sourceId(), command.targetId(), command.reason(), key,
                    mapper.valueToTree(metadata), now);

            ObjectNode response = mapper.createObjectNode().put("sourcePlaceId", command.sourceId())
                    .put("targetPlaceId", command.targetId()).put("recordStatus", "MERGED")
                    .put("mergedIntoPlaceId", command.targetId());
            moved.forEach((name, count) -> response.put(name, ((Number) count).longValue()));
            changes.remember(actor, MERGE, key, hash, response.toString());

            // The fanpage-service owns its own database. Make its idempotent association change last;
            // any error rolls back this service's place/post transaction.
            try {
                fanpages.mergeOfficialFanpage(command.sourceId(), command.targetId());
            } catch (RuntimeException failure) {
                var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
                for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
                    if (cause instanceof FeignException.Conflict || (cause instanceof FeignException feign && feign.status() == 409)) {
                        throw PlaceChangeService.failure(409, "FANPAGE_PLACE_CONFLICT",
                                "Resolve the Official Fanpage conflict before merging Places");
                    }
                }
                throw PlaceChangeService.failure(503, "SERVICE_UNAVAILABLE",
                        "Cannot preserve the Official Fanpage association right now");
            }
            return response;
        });
    }

    public JsonNode relocate(String sourceId, JsonNode body, String key) {
        String actor = requireAdmin();
        requireKey(key);
        RelocateCommand command = relocateCommand(sourceId, body);
        String hash = hash(RELOCATE, command);
        return transaction.execute(status -> {
            changes.lock("place-change:" + actor + ":" + RELOCATE + ":" + key);
            var replay = changes.replay(actor, RELOCATE, key);
            if (replay.isPresent()) return replay(actor, RELOCATE, hash, replay.get());

            Map<String, Object> source = changes.lockPlace(command.sourceId())
                    .orElseThrow(() -> failure(404, "PLACE_NOT_FOUND", "Place not found"));
            validateActivePlace(source, "source");
            String newPlaceId = UUID.randomUUID().toString();
            Instant now = clock.instant();
            changes.relocate(source, newPlaceId, command.address(), command.latitude(), command.longitude(), now);

            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("source", snapshot(source));
            metadata.put("newPlaceId", newPlaceId);
            metadata.put("newAddress", command.address());
            metadata.put("newLatitude", command.latitude());
            metadata.put("newLongitude", command.longitude());
            changes.audit(actor, "RELOCATE", command.sourceId(), newPlaceId, command.reason(), key,
                    mapper.valueToTree(metadata), now);

            ObjectNode response = mapper.createObjectNode().put("sourcePlaceId", command.sourceId())
                    .put("newPlaceId", newPlaceId).put("sourceBusinessStatus", "RELOCATED")
                    .put("businessStatus", "ACTIVE");
            changes.remember(actor, RELOCATE, key, hash, response.toString());
            return response;
        });
    }

    private String requireAdmin() {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) {
            throw failure(401, "UNAUTHENTICATED", "Authentication required");
        }
        if (!admin(CurrentUserContext.getRoles())) {
            throw failure(403, "PERMISSION_DENIED", "System administrator role required");
        }
        ApiResponse<PostAccountClient.Account> account = AccountVerification.fetch(accounts, actor);
        if (account == null || !account.success() || account.data() == null
                || !actor.equals(account.data().id()) || !"ACTIVE".equals(account.data().status())
                || !admin(account.data().roles())) {
            throw failure(403, "PERMISSION_DENIED", "Active system administrator account required");
        }
        return actor;
    }

    private static boolean admin(List<String> roles) {
        return roles != null && (roles.contains("ADMIN") || roles.contains("ROLE_ADMIN"));
    }

    private static void requireKey(String key) {
        if (key == null || key.isBlank() || key.length() < 1 || key.length() > 128) {
            throw failure(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");
        }
    }

    private MergeCommand mergeCommand(String sourceId, JsonNode body) {
        if (invalidId(sourceId) || body == null || !body.isObject() || body.size() != 2
                || !body.has("targetPlaceId") || !body.has("reason")
                || !body.get("targetPlaceId").isTextual() || !body.get("reason").isTextual()) {
            throw failure(422, "INVALID_PLACE_MERGE", "Body must contain targetPlaceId and reason");
        }
        String target = body.get("targetPlaceId").textValue().strip();
        String reason = body.get("reason").textValue().strip();
        if (invalidId(target) || reason.isBlank() || reason.length() > 2000) {
            throw failure(422, "INVALID_PLACE_MERGE", "Invalid targetPlaceId or reason");
        }
        return new MergeCommand(sourceId, target, reason);
    }

    private RelocateCommand relocateCommand(String sourceId, JsonNode body) {
        if (invalidId(sourceId) || body == null || !body.isObject() || body.size() != 2
                || !body.has("location") || !body.has("reason") || !body.get("reason").isTextual()) {
            throw failure(422, "INVALID_PLACE_RELOCATION", "Body must contain location and reason");
        }
        JsonNode location = body.get("location");
        String reason = body.get("reason").textValue().strip();
        if (!location.isObject() || location.size() != 3 || !location.has("address")
                || !location.has("latitude") || !location.has("longitude")
                || !location.get("address").isTextual() || !location.get("latitude").isNumber()
                || !location.get("longitude").isNumber()) {
            throw failure(422, "INVALID_PLACE_RELOCATION", "Location requires address, latitude and longitude");
        }
        String address = location.get("address").textValue().strip();
        double latitude = location.get("latitude").doubleValue();
        double longitude = location.get("longitude").doubleValue();
        if (address.isBlank() || address.length() > 2000 || reason.isBlank() || reason.length() > 2000
                || !Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw failure(422, "INVALID_PLACE_RELOCATION", "Invalid address, coordinates or reason");
        }
        return new RelocateCommand(sourceId, address, latitude, longitude, reason);
    }

    private static boolean invalidId(String id) {
        return id == null || id.isBlank() || id.length() > 255;
    }

    private static void validateMergePlaces(Map<String, Object> source, Map<String, Object> target) {
        if (source == null || target == null) throw failure(404, "PLACE_NOT_FOUND", "Source or target Place not found");
        validateActivePlace(source, "source");
        validateActivePlace(target, "target");
    }

    private static void validateActivePlace(Map<String, Object> place, String role) {
        if (!"ACTIVE".equals(place.get("record_status"))
                || "RELOCATED".equals(place.get("business_status"))) {
            throw failure(409, "PLACE_STATE_CONFLICT", "The " + role + " Place is not eligible for this operation");
        }
    }

    private static boolean sameAddress(Object source, Object target) {
        if (!(source instanceof String sourceAddress) || !(target instanceof String targetAddress)) return false;
        return normalizeAddress(sourceAddress).equals(normalizeAddress(targetAddress));
    }

    private static String normalizeAddress(String address) {
        String normalized = Normalizer.normalize(address.strip(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        while (normalized.contains("  ")) normalized = normalized.replace("  ", " ");
        return normalized;
    }

    private static Map<String, Object> byId(List<Map<String, Object>> rows, String id) {
        return rows.stream().filter(row -> id.equals(row.get("id"))).findFirst().orElse(null);
    }

    private static Map<String, Object> snapshot(Map<String, Object> row) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        for (String field : List.of("id", "name", "primary_category_id", "address", "latitude", "longitude",
                "business_status", "record_status", "merged_into_place_id", "relocated_to_place_id")) {
            snapshot.put(field, row.get(field));
        }
        return snapshot;
    }

    private JsonNode replay(String actor, String operation, String hash, Map<String, Object> replay) {
        if (!hash.equals(replay.get("request_hash"))) {
            throw failure(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another payload");
        }
        try {
            return mapper.readTree((String) replay.get("body"));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Invalid stored Place change response", failure);
        }
    }

    private String hash(String operation, Object command) {
        try {
            byte[] bytes = (operation + "|" + mapper.writeValueAsString(command)).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (JsonProcessingException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static PostPayloadFailure failure(int status, String code, String message) {
        return new PostPayloadFailure(status, code, message);
    }

    private record MergeCommand(String sourceId, String targetId, String reason) {}
    private record RelocateCommand(String sourceId, String address, double latitude, double longitude, String reason) {}
}
