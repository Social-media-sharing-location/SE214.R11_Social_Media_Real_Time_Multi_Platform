package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.event.PlaceModerationEvent;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.dto.ProposalDecisionPayload;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.ProposalDecisionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

@Service
public class ProposalDecisionService {
    private final ProposalDecisionRepository proposals;
    private final PlaceLinkedPostRepository posts;
    private final PostAccountClient accounts;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    public ProposalDecisionService(ProposalDecisionRepository proposals, PlaceLinkedPostRepository posts,
                                   PostAccountClient accounts, ObjectMapper mapper, PlatformTransactionManager transactions) {
        this(proposals, posts, accounts, mapper, transactions, Clock.systemUTC());
    }

    ProposalDecisionService(ProposalDecisionRepository proposals, PlaceLinkedPostRepository posts,
                            PostAccountClient accounts, ObjectMapper mapper, PlatformTransactionManager transactions, Clock clock) {
        this.proposals = proposals;
        this.posts = posts;
        this.accounts = accounts;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    public JsonNode decide(String id, JsonNode body, String key) {
        String actor = CurrentUserContext.getUserId();
        if (actor == null || actor.isBlank()) throw new PostPayloadFailure(401, "UNAUTHENTICATED", "Authentication required");
        if (!CurrentUserContext.hasAdminRole()) {
            throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Administrator role required");
        }
        ProposalDecisionPayload.validate(body);
        if (key == null || key.isBlank() || key.length() > 128) throw new PostPayloadFailure(400, "BAD_REQUEST", "Idempotency-Key is required (1–128 characters)");
        // Remote checks happen before opening a transaction or acquiring DB locks.
        var account = AccountVerification.fetch(accounts, actor);
        if (account == null || !account.success() || account.data() == null || !actor.equals(account.data().id())
                || !"ACTIVE".equals(account.data().status())
                || !CurrentUserContext.hasAdminRole(account.data().roles())) throw new PostPayloadFailure(403, "PERMISSION_DENIED", "Active administrator account required");
        String hash = hash(id, body);
        return transaction.execute(status -> {
            posts.lock("decide-proposal:" + actor + ":" + key);
            var replay = proposals.replay(actor, key);
            if (replay.isPresent()) {
                if (!hash.equals(replay.get().get("request_hash"))) throw new PostPayloadFailure(409, "IDEMPOTENCY_KEY_REUSED", "Key already used with another request");
                try { return mapper.readTree((String) replay.get().get("body")); }
                catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
            }
            Map<String,Object> proposal = proposals.lockProposal(id)
                    .orElseThrow(() -> new PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Proposal not found"));
            boolean approve = "APPROVE".equals(body.path("decision").asText());
            String expected = approve ? "APPROVED" : "REJECTED";
            if (!"PENDING".equals(proposal.get("status"))) {
                if (!expected.equals(proposal.get("status"))) throw new PostPayloadFailure(409, "PROPOSAL_ALREADY_DECIDED", "Proposal already has the opposite decision");
            } else if (approve) {
                JsonNode location = body.get("location");
                if (location == null) location = mapper.valueToTree(Map.of(
                        "address", proposal.get("address") == null ? "" : proposal.get("address"),
                        "latitude", proposal.get("latitude") == null ? "" : proposal.get("latitude"),
                        "longitude", proposal.get("longitude") == null ? "" : proposal.get("longitude")));
                ProposalDecisionPayload.validateLocation(location);
                String areaId = ProposalDecisionPayload.areaId(body);
                String priceLevel = ProposalDecisionPayload.priceLevel(body);
                if (areaId != null && !proposals.areaExists(areaId)) {
                    throw new PostPayloadFailure(422, "INVALID_PROPOSAL_PAYLOAD", "Unknown areaId: " + areaId);
                }
                String place = UUID.randomUUID().toString();
                Instant now = clock.instant();
                proposals.approve(proposal, place, location, areaId, priceLevel, actor, now);
                announce(proposal, actor, "PLACE", place, "APPROVED", null, now);
            } else {
                String reason = body.get("reason").textValue();
                Instant now = clock.instant();
                proposals.reject(id, reason, actor, now);
                announce(proposal, actor, "PROPOSAL", id, "REJECTED", reason, now);
            }
            var response = proposals.response(proposals.lockProposal(id).orElseThrow(), mapper);
            proposals.remember(actor, key, hash, response.toString());
            return response;
        });
    }

    /**
     * Only the first decision of a PENDING proposal is announced; a replay of the same decision
     * changes nothing and therefore notifies nobody again.
     */
    private void announce(Map<String,Object> proposal, String actor, String targetType, String targetId,
                          String decision, String reason, Instant now) {
        String eventId = UUID.randomUUID().toString();
        var event = new PlaceModerationEvent(eventId, PlaceModerationEvent.PROPOSAL_DECIDED,
                (String) proposal.get("proposer_id"), actor, targetType, targetId, decision, reason, now);
        try {
            proposals.moderationEvent(eventId, event.eventType(), (String) proposal.get("id"), mapper.writeValueAsString(event));
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private String hash(String id, JsonNode body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                    (mapper.writeValueAsString(id) + "\n" + mapper.writeValueAsString(canonical(body))).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException | java.io.IOException failure) { throw new IllegalStateException(failure); }
    }

    private Object canonical(JsonNode node) {
        if (!node.isObject()) return node;
        var sorted = new TreeMap<String,Object>();
        node.fields().forEachRemaining(field -> sorted.put(field.getKey(), canonical(field.getValue())));
        return sorted;
    }
}
