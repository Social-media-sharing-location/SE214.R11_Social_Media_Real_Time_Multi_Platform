package com.socialapp.post.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Repository
public class ProposalDecisionRepository {
    private final JdbcTemplate jdbc;
    private final String schema;

    public ProposalDecisionRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    public Optional<Map<String, Object>> lockProposal(String id) {
        return jdbc.queryForList("select * from " + schema + "place_proposals where id=? for update", id).stream().findFirst();
    }

    public Optional<Map<String, Object>> replay(String actor, String key) {
        return jdbc.queryForList("select request_hash,response_body::text as body from " + schema
                + "post_idempotency where actor_id=? and operation='DECIDE_PROPOSAL' and request_key=?", actor, key).stream().findFirst();
    }

    public void remember(String actor, String key, String hash, String response) {
        jdbc.update("insert into " + schema + "post_idempotency(actor_id,operation,request_key,request_hash,response_status,response_body) "
                + "values (?,'DECIDE_PROPOSAL',?,?,200,?::jsonb)", actor, key, hash, response);
    }

    public boolean areaExists(String areaId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from " + schema + "areas where id=?)", Boolean.class, areaId));
    }

    public void approve(Map<String, Object> proposal, String place, JsonNode location, String actor, Instant now) {
        approve(proposal, place, location, null, null, actor, now);
    }

    public void approve(Map<String, Object> proposal, String place, JsonNode location,
                        String areaId, String priceLevel, String actor, Instant now) {
        String id = (String) proposal.get("id");
        jdbc.update("insert into " + schema + "places(id,name,primary_category_id,address,latitude,longitude,cover_image_url,area_id,price_level,created_at,updated_at) values (?,?,?,?,?,?,?,?,?,?,?)",
                place, proposal.get("name"), proposal.get("primary_category_id"), location.get("address").textValue(),
                location.get("latitude").doubleValue(), location.get("longitude").doubleValue(),
                proposal.get("cover_image_url"), areaId, priceLevel, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("insert into " + schema + "place_secondary_categories(place_id,category_id) select ?,category_id from "
                + schema + "place_proposal_secondary_categories where proposal_id=?", place, id);
        jdbc.update("update " + schema + "place_proposals set status='APPROVED',place_id=?,address=?,latitude=?,longitude=?,decided_at=?,decided_by=? where id=?",
                place, location.get("address").textValue(), location.get("latitude").doubleValue(), location.get("longitude").doubleValue(), Timestamp.from(now), actor, id);
        enqueueJob(id, "APPROVE", place, actor, null);
    }

    public void reject(String id, String reason, String actor, Instant now) {
        jdbc.update("update " + schema + "place_proposals set status='REJECTED',rejection_reason=?,decided_at=?,decided_by=? where id=?",
                reason, Timestamp.from(now), actor, id);
        enqueueJob(id, "REJECT", null, actor, reason);
    }

    private void enqueueJob(String id, String decision, String place, String actor, String reason) {
        jdbc.update("insert into " + schema + "proposal_post_jobs(proposal_id,decision,place_id,actor_id,reason) values (?,?,?,?,?)",
                id, decision, place, actor, reason);
    }

    public JsonNode response(Map<String, Object> proposal, ObjectMapper mapper) {
        String id = (String) proposal.get("id");
        var response = new LinkedHashMap<String, Object>();
        response.put("id", id);
        response.put("status", proposal.get("status"));
        response.put("name", proposal.get("name"));
        response.put("primaryCategoryId", proposal.get("primary_category_id"));
        response.put("secondaryCategoryIds", jdbc.queryForList("select category_id from " + schema
                + "place_proposal_secondary_categories where proposal_id=? order by category_id", String.class, id));
        response.put("imageIds", jdbc.queryForList("select media_id from " + schema + "proposal_images where proposal_id=? order by media_id", String.class, id));
        response.put("createdAt", ((Timestamp) proposal.get("created_at")).toInstant().toString());
        for (String field : new String[]{"address", "latitude", "longitude"}) {
            if (proposal.get(field) != null) response.put(field, proposal.get(field));
        }
        if (proposal.get("place_id") != null) response.put("placeId", proposal.get("place_id"));
        if (proposal.get("rejection_reason") != null) response.put("rejectionReason", proposal.get("rejection_reason"));
        return mapper.valueToTree(response);
    }

    public Optional<Map<String, Object>> nextJob() {
        return jdbc.queryForList("select * from " + schema + "proposal_post_jobs where completed_at is null "
                + "order by created_at,proposal_id limit 1 for update skip locked").stream().findFirst();
    }

    public Optional<Map<String, Object>> nextPost(String proposal) {
        // The job row serializes processors for this Proposal. Do not skip the
        // oldest Post: its outcome determines cooldown for later pending Reviews.
        return jdbc.queryForList("select * from " + schema + "posts where place_proposal_id=? and publish_status='PENDING_PLACE' "
                + "order by created_at,id limit 1 for update", proposal).stream().findFirst();
    }

    public void complete(String proposal, Instant now) {
        jdbc.update("update " + schema + "proposal_post_jobs set completed_at=? where proposal_id=?", Timestamp.from(now), proposal);
    }

    public void publish(String id, String place, Instant now) {
        jdbc.update("update " + schema + "posts set publish_status='PUBLISHED',place_id=?,place_proposal_id=null,published_at=?,updated_at=?,version=version+1 "
                + "where id=? and publish_status='PENDING_PLACE'", place, Timestamp.from(now), Timestamp.from(now), id);
    }

    public void ledger(String id, String actor, String place, Instant now) {
        jdbc.update("insert into " + schema + "review_creation_ledger(author_id,place_id,review_post_id,created_at) values (?,?,?,?)",
                actor, place, id, Timestamp.from(now));
    }

    public void discard(String id, String reason, Instant now) {
        jdbc.update("update " + schema + "posts set publish_status='DISCARDED',discard_reason=?,updated_at=?,version=version+1 "
                + "where id=? and publish_status='PENDING_PLACE'", reason, Timestamp.from(now), id);
    }

    /** PROPOSAL_DECIDED / PENDING_POST_PUBLISHED, committed with the change they announce. */
    public void moderationEvent(String eventId, String eventType, String aggregate, String json) {
        jdbc.update("insert into " + schema + "post_outbox(event_id,event_type,aggregate_id,payload) values (?::uuid,?,?,?::jsonb)",
                eventId, eventType, aggregate, json);
    }

    public void discardEvent(String eventId, String post, String json) {
        jdbc.update("insert into " + schema + "post_outbox(event_id,event_type,aggregate_id,payload) values (?::uuid,'POST_DISCARDED',?,?::jsonb)", eventId, post, json);
    }
}
