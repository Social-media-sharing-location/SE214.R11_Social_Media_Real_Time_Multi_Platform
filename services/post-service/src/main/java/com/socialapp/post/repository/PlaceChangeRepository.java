package com.socialapp.post.repository;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class PlaceChangeRepository {
    private final JdbcTemplate jdbc;
    private final String schema;

    public PlaceChangeRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    public void lock(String key) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, key);
    }

    public Optional<Map<String, Object>> replay(String actor, String operation, String key) {
        return jdbc.queryForList("select request_hash,response_body::text as body from " + schema
                + "post_idempotency where actor_id=? and operation=? and request_key=?", actor, operation, key)
                .stream().findFirst();
    }

    public void remember(String actor, String operation, String key, String hash, String response) {
        jdbc.update("insert into " + schema
                        + "post_idempotency(actor_id,operation,request_key,request_hash,response_status,response_body) "
                        + "values (?,?,?,?,200,?::jsonb)",
                actor, operation, key, hash, response);
    }

    /** Locks all selected Places in a stable bytewise id order before any merge mutation. */
    public List<Map<String, Object>> lockPlaces(String firstId, String secondId) {
        return jdbc.queryForList("select * from " + schema
                + "places where id in (?,?) order by id for update", firstId, secondId);
    }

    public Optional<Map<String, Object>> lockPlace(String id) {
        return jdbc.queryForList("select * from " + schema + "places where id=? for update", id).stream().findFirst();
    }

    public Map<String, Object> mergeReferences(String sourceId, String targetId, Instant now) {
        Map<String, Object> moved = new java.util.LinkedHashMap<>();
        moved.put("shares", jdbc.queryForObject("select count(*) from " + schema
                + "posts where place_id=? and post_type='SHARE'", Long.class, sourceId));
        moved.put("reviews", jdbc.queryForObject("select count(*) from " + schema
                + "posts where place_id=? and post_type='REVIEW'", Long.class, sourceId));
        moved.put("placeProposals", jdbc.queryForObject("select count(*) from " + schema
                + "place_proposals where place_id=?", Long.class, sourceId));
        moved.put("reviewReplies", jdbc.queryForObject("select count(*) from " + schema
                + "fanpage_review_replies where place_id=?", Long.class, sourceId));

        jdbc.update("insert into " + schema + "place_secondary_categories(place_id,category_id) "
                + "select ?,category_id from " + schema
                + "place_secondary_categories where place_id=? on conflict do nothing", targetId, sourceId);
        jdbc.update("delete from " + schema + "place_secondary_categories where place_id=?", sourceId);
        jdbc.update("update " + schema + "posts set place_id=? where place_id=?", targetId, sourceId);
        jdbc.update("update " + schema + "place_proposals set place_id=? where place_id=?", targetId, sourceId);
        jdbc.update("update " + schema + "proposal_post_jobs set place_id=? where place_id=? and completed_at is null",
                targetId, sourceId);
        jdbc.update("update " + schema + "review_creation_ledger set place_id=? where place_id=?", targetId, sourceId);
        jdbc.update("update " + schema + "fanpage_review_replies set place_id=? where place_id=?", targetId, sourceId);
        jdbc.update("update " + schema + "places set record_status='MERGED',merged_into_place_id=?,updated_at=? where id=?",
                targetId, Timestamp.from(now), sourceId);
        return moved;
    }

    public void relocate(Map<String, Object> source, String newPlaceId, String address,
                           double latitude, double longitude, Instant now) {
        jdbc.update("insert into " + schema
                        + "places(id,name,primary_category_id,address,latitude,longitude,business_status,record_status,created_at,updated_at) "
                        + "values (?,?,?,?,?,?,'ACTIVE','ACTIVE',?,?)",
                newPlaceId, source.get("name"), source.get("primary_category_id"), address,
                latitude, longitude, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("insert into " + schema + "place_secondary_categories(place_id,category_id) "
                + "select ?,category_id from " + schema + "place_secondary_categories where place_id=?",
                newPlaceId, source.get("id"));
        jdbc.update("update " + schema
                        + "places set business_status='RELOCATED',relocated_to_place_id=?,updated_at=? where id=?",
                newPlaceId, Timestamp.from(now), source.get("id"));
    }

    public void ratingSummary(String placeId, Double rating, int reviewCount) {
        jdbc.update("insert into " + schema
                        + "place_rating_summary(place_id,rating,review_count,summary_version) values (?,?,?,1) "
                        + "on conflict (place_id) do update set rating=excluded.rating,review_count=excluded.review_count,"
                        + "summary_version=" + schema + "place_rating_summary.summary_version+1",
                placeId, rating, reviewCount);
    }

    public void clearRatingSummary(String placeId) {
        jdbc.update("delete from " + schema + "place_rating_summary where place_id=?", placeId);
    }

    public void audit(String actor, String action, String sourceId, String targetId, String reason,
                      String requestKey, JsonNode metadata, Instant now) {
        jdbc.update("insert into " + schema
                        + "place_change_audit(actor_id,action,source_place_id,target_place_id,reason,request_key,metadata,created_at) "
                        + "values (?,?,?,?,?,?,?::jsonb,?)",
                actor, action, sourceId, targetId, reason, requestKey, metadata.toString(), Timestamp.from(now));
    }
}
