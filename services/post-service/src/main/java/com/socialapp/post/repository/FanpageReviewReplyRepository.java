package com.socialapp.post.repository;

import com.socialapp.post.dto.FanpageReviewReplyResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Repository
public class FanpageReviewReplyRepository {

    private final JdbcTemplate jdbc;
    private final String schema;

    public FanpageReviewReplyRepository(
            JdbcTemplate jdbc,
            @Value("${spring.flyway.default-schema:public}") String schema) {
        this.jdbc = jdbc;
        this.schema = (schema == null || schema.isBlank()) ? "" : "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    public void lock(String key) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, key);
    }

    public Optional<Map<String, Object>> replay(String actor, String operation, String key) {
        return jdbc.queryForList(
                "select request_hash, response_body::text as body from " + schema
                        + "post_idempotency where actor_id = ? and operation = ? and request_key = ?",
                actor, operation, key).stream().findFirst();
    }

    public void remember(String actor, String operation, String key, int status, String hash, String json) {
        jdbc.update(
                "insert into " + schema
                        + "post_idempotency(actor_id,operation,request_key,request_hash,response_status,response_body) "
                        + "values (?, ?, ?, ?, ?, ?::jsonb)",
                actor, operation, key, hash, status, json);
    }

    public Optional<Map<String, Object>> findReviewWithPlace(String reviewId) {
        return jdbc.queryForList(
                "select p.id, p.author_id, p.privacy, p.post_type, p.publish_status, p.place_id, "
                        + "pl.business_status, pl.record_status "
                        + "from " + schema + "posts p "
                        + "join " + schema + "review_data r on r.post_id = p.id "
                        + "left join " + schema + "places pl on pl.id = p.place_id "
                        + "where p.id = ? and p.post_type = 'REVIEW'",
                reviewId).stream().findFirst();
    }

    public void insert(
            String id,
            String reviewPostId,
            String placeId,
            String fanpageId,
            String fanpageName,
            String responderUserId,
            String content,
            Instant now) {
        Timestamp ts = Timestamp.from(now);
        jdbc.update(
                "insert into " + schema + "fanpage_review_replies("
                        + "id, review_post_id, place_id, fanpage_id, fanpage_name, responder_user_id, content, created_at, updated_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, reviewPostId, placeId, fanpageId, fanpageName, responderUserId, content, ts, ts);
    }

    public List<FanpageReviewReplyResponse> listByReviewId(String reviewPostId) {
        return jdbc.query(
                "select id, review_post_id, place_id, fanpage_id, fanpage_name, content, created_at, updated_at "
                        + "from " + schema + "fanpage_review_replies "
                        + "where review_post_id = ? "
                        + "order by created_at asc, id asc",
                (rs, rowNum) -> new FanpageReviewReplyResponse(
                        rs.getString("id"),
                        rs.getString("review_post_id"),
                        rs.getString("place_id"),
                        rs.getString("fanpage_id"),
                        rs.getString("fanpage_name"),
                        true,
                        rs.getString("content"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()
                ),
                reviewPostId);
    }

    public Map<String, List<FanpageReviewReplyResponse>> listByReviewIds(List<String> reviewIds) {
        if (reviewIds == null || reviewIds.isEmpty()) {
            return Collections.emptyMap();
        }
        String placeholders = reviewIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        Map<String, List<FanpageReviewReplyResponse>> grouped = new LinkedHashMap<>();
        jdbc.query(
                "select id, review_post_id, place_id, fanpage_id, fanpage_name, content, created_at, updated_at "
                        + "from " + schema + "fanpage_review_replies "
                        + "where review_post_id in (" + placeholders + ") "
                        + "order by created_at asc, id asc",
                rs -> {
                    String reviewId = rs.getString("review_post_id");
                    grouped.computeIfAbsent(reviewId, k -> new ArrayList<>())
                            .add(new FanpageReviewReplyResponse(
                                    rs.getString("id"),
                                    reviewId,
                                    rs.getString("place_id"),
                                    rs.getString("fanpage_id"),
                                    rs.getString("fanpage_name"),
                                    true,
                                    rs.getString("content"),
                                    rs.getTimestamp("created_at").toInstant(),
                                    rs.getTimestamp("updated_at").toInstant()
                            ));
                },
                reviewIds.toArray());
        return grouped;
    }

    public void enqueueEvent(String eventType, String aggregateId, String json) {
        jdbc.update(
                "insert into " + schema + "post_outbox(event_id,event_type,aggregate_id,payload) values (?::uuid,?,?,?::jsonb)",
                java.util.UUID.randomUUID().toString(), eventType, aggregateId, json);
    }
}
