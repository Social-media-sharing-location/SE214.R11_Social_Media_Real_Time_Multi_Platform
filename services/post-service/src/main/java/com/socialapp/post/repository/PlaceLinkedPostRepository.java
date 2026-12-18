package com.socialapp.post.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.socialapp.post.dto.FanpageReviewReplyResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Repository
public class PlaceLinkedPostRepository {
    private final JdbcTemplate jdbc;
    private final String schema;

    public PlaceLinkedPostRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    public void lock(String key) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, key);
    }

    /** Plain read of a Place: no row lock, for checks made while a slow call (media-service) is still to come. */
    public Optional<Map<String, Object>> placeSnapshot(String id) {
        return jdbc.queryForList("select * from " + schema + "places where id = ?", id).stream().findFirst();
    }

    public Optional<Map<String, Object>> place(String id) {
        return jdbc.queryForList("select * from " + schema + "places where id = ? for update", id).stream().findFirst();
    }

    public boolean interactive(String place) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + schema
                + "places where id=? and record_status='ACTIVE' and business_status in ('ACTIVE','TEMPORARILY_CLOSED'))", Boolean.class, place));
    }

    public boolean isTyped(String id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + schema
                + "posts where id = ? and post_type is not null)", Boolean.class, id));
    }

    public Optional<String> postType(String id) {
        return jdbc.query("select post_type from " + schema + "posts where id = ?",
                (rs, row) -> rs.getString(1), id).stream().findFirst();
    }

    public Optional<String> postAuthor(String id) {
        return jdbc.query("select author_id from " + schema + "posts where id = ?",
                (rs, row) -> rs.getString(1), id).stream().findFirst();
    }

    public Optional<Map<String, Object>> proposal(String id) {
        return jdbc.queryForList("select * from " + schema + "place_proposals where id = ? for update", id).stream().findFirst();
    }

    public Optional<Map<String, Object>> replay(String actor, String key) {
        return replay(actor, "CREATE_POST", key);
    }

    public Optional<Map<String, Object>> replay(String actor, String operation, String key) {
        return jdbc.queryForList("select request_hash, response_body::text as body from " + schema
                + "post_idempotency where actor_id = ? and operation = ? and request_key = ?", actor, operation, key)
                .stream().findFirst();
    }

    public void remember(String actor, String key, String hash, String json) {
        remember(actor, "CREATE_POST", key, hash, 201, json);
    }

    public void remember(String actor, String operation, String key, String hash, int status, String json) {
        jdbc.update("insert into " + schema + "post_idempotency(actor_id,operation,request_key,request_hash,response_status,response_body) "
                + "values (?, ?, ?, ?, ?, ?::jsonb)", actor, operation, key, hash, status, json);
    }

    public Optional<Instant> lastReview(String actor, String place) {
        return jdbc.query("select max(created_at) from " + schema
                        + "review_creation_ledger where author_id = ? and place_id = ?",
                (rs, row) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(), actor, place)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public boolean attributeAllowed(String category, String attribute) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + schema
                + "category_attributes where category_id = ? and attribute_id = ?)", Boolean.class, category, attribute));
    }

    /** True when the attribute belongs to the Place's primary category or any of its secondary categories. */
    public boolean attributeAllowedForPlace(String placeId, String attribute) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                    select 1
                    from %1$scategory_attributes ca
                    where ca.attribute_id = ?
                      and (
                          ca.category_id = (select primary_category_id from %1$splaces where id = ?)
                          or exists (
                              select 1 from %1$splace_secondary_categories sc
                              where sc.place_id = ? and sc.category_id = ca.category_id
                          )
                      )
                )
                """.formatted(schema), Boolean.class, attribute, placeId, placeId));
    }

    /** True when the attribute belongs to the Proposal's primary category or any of its secondary categories. */
    public boolean attributeAllowedForProposal(String proposalId, String attribute) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                    select 1
                    from %1$scategory_attributes ca
                    where ca.attribute_id = ?
                      and (
                          ca.category_id = (select primary_category_id from %1$splace_proposals where id = ?)
                          or exists (
                              select 1 from %1$splace_proposal_secondary_categories sc
                              where sc.proposal_id = ? and sc.category_id = ca.category_id
                          )
                      )
                )
                """.formatted(schema), Boolean.class, attribute, proposalId, proposalId));
    }

    public Optional<String> reviewPlaceId(String postId) {
        return jdbc.query("select place_id from " + schema + "posts where id = ? and post_type = 'REVIEW' and place_id is not null",
                (rs, row) -> rs.getString(1), postId).stream().findFirst();
    }

    /**
     * SE214-33: recomputes and persists {@code place_attribute_summary} for a Place using
     * each author's latest PUBLISHED REVIEW that answered each attribute.
     */
    @org.springframework.transaction.annotation.Transactional
    public void recalculateAttributeSummary(String placeId) {
        if (placeId == null || placeId.isBlank()) {
            return;
        }
        lock("place-attribute-summary:" + placeId);
        jdbc.update("delete from " + schema + "place_attribute_summary where place_id = ?", placeId);
        jdbc.update("""
                with effective as (
                    select distinct on (p.author_id collate "C", a.attribute_id collate "C")
                           a.attribute_id,
                           a.score
                    from %1$sposts p
                    join %1$sreview_attribute_answers a on a.review_post_id = p.id
                    where p.place_id = ?
                      and p.post_type = 'REVIEW'
                      and p.publish_status = 'PUBLISHED'
                      and p.published_at is not null
                    order by p.author_id collate "C", a.attribute_id collate "C", p.published_at desc, p.id collate "C" desc
                )
                insert into %1$splace_attribute_summary
                    (place_id, attribute_id, respondents, average_score, positive_count, negative_count)
                select ?,
                       e.attribute_id,
                       count(*)::int,
                       round(avg(e.score::numeric), 4),
                       count(*) filter (where e.score >= 4)::int,
                       count(*) filter (where e.score <= 2)::int
                from effective e
                group by e.attribute_id
                """.formatted(schema), placeId, placeId);
    }

    public void insert(String id, String actor, JsonNode body, List<String> mediaUrls, Instant now) {
        String place = body.has("placeId") ? body.get("placeId").textValue() : null;
        String proposal = body.has("placeProposalId") ? body.get("placeProposalId").textValue() : null;
        boolean review = "REVIEW".equals(body.path("postType").textValue());
        jdbc.update("insert into " + schema + "posts(id,author_id,content,privacy,post_type,place_id,place_proposal_id,"
                        + "publish_status,published_at,edit_count,version,created_at,updated_at) values (?,?,?,?,?,?,?,?,?,?,1,?,?)",
                id, actor, body.has("content") ? body.get("content").textValue() : null, body.get("visibility").textValue(),
                body.get("postType").textValue(), place, proposal, place == null ? "PENDING_PLACE" : "PUBLISHED",
                place == null ? null : java.sql.Timestamp.from(now), review ? null : 0,
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
        for (String url : mediaUrls) {
            jdbc.update("insert into " + schema + "post_media_urls(post_id,media_url) values (?,?)", id, url);
        }
        if (review) {
            jdbc.update("insert into " + schema + "review_data(post_id,author_score) values (?,?)",
                    id, body.path("review").path("authorScore").intValue());
            for (JsonNode answer : body.path("review").path("attributes")) {
                jdbc.update("insert into " + schema + "review_attribute_answers(review_post_id,attribute_id,score) values (?,?,?)",
                        id, answer.path("attributeId").textValue(), answer.path("score").intValue());
            }
            if (place != null) {
                jdbc.update("insert into " + schema + "review_creation_ledger(author_id,place_id,review_post_id,created_at) values (?,?,?,?)",
                        actor, place, id, java.sql.Timestamp.from(now));
            }
        }
    }

    public Optional<Map<String, Object>> find(String id) {
        return jdbc.queryForList("select p.*, r.author_score, coalesce(r.edit_count,p.edit_count) as effective_edits, "
                + "coalesce(r.version, p.version) as effective_version, r.version as review_version from "
                + schema + "posts p left join " + schema + "review_data r on r.post_id=p.id where p.id=? and p.post_type is not null", id)
                .stream().findFirst();
    }

    public Optional<Map<String, Object>> findForUpdate(String id) {
        return jdbc.queryForList("select p.*, r.author_score, coalesce(r.edit_count,p.edit_count) as effective_edits, "
                + "coalesce(r.version, p.version) as effective_version, r.version as review_version from "
                + schema + "posts p left join " + schema + "review_data r on r.post_id=p.id where p.id=? and p.post_type is not null for update of p", id)
                .stream().findFirst();
    }

    public int updateReviewData(String id, int authorScore, long currentReviewVersion) {
        return jdbc.update("update " + schema + "review_data set author_score = ?, edit_count = edit_count + 1, "
                + "version = version + 1 where post_id = ? and version = ? and edit_count < 2",
                authorScore, id, currentReviewVersion);
    }

    public int reviewEditCount(String id) {
        Integer edits = jdbc.queryForObject("select edit_count from " + schema + "review_data where post_id = ?", Integer.class, id);
        return edits == null ? 0 : edits;
    }

    public long reviewVersion(String id) {
        Long ver = jdbc.queryForObject("select version from " + schema + "review_data where post_id = ?", Long.class, id);
        return ver == null ? 1 : ver;
    }

    public void recordRevision(String postId, int revisionNo, String changedFields, String actorId, Instant now) {
        jdbc.update("insert into " + schema + "review_revision_history(post_id, revision_no, changed_fields, actor_id, created_at) "
                + "values (?, ?, ?, ?, ?)", postId, revisionNo, changedFields, actorId, java.sql.Timestamp.from(now));
    }

    public void updatePostContent(String id, String content, Instant now) {
        jdbc.update("update " + schema + "posts set content = ?, updated_at = ?, version = version + 1 where id = ?",
                content, java.sql.Timestamp.from(now), id);
    }

    public void updateReviewAttributes(String postId, List<Map<String, Object>> attributes) {
        jdbc.update("delete from " + schema + "review_attribute_answers where review_post_id = ?", postId);
        for (Map<String, Object> attr : attributes) {
            jdbc.update("insert into " + schema + "review_attribute_answers(review_post_id, attribute_id, score) values (?, ?, ?)",
                    postId, attr.get("attributeId"), ((Number) attr.get("score")).intValue());
        }
    }

    public void updatePostMedia(String postId, List<String> mediaUrls) {
        jdbc.update("delete from " + schema + "post_media_urls where post_id = ?", postId);
        for (String url : mediaUrls) {
            jdbc.update("insert into " + schema + "post_media_urls(post_id, media_url) values (?, ?)", postId, url);
        }
    }

    /**
     * Consumes one SHARE edit atomically. The predicate re-checks type, state, the two-edit limit and the version the
     * caller read, so concurrent or replayed requests can never push edit_count past 2 or count one change twice.
     */
    public int updateShare(String id, String content, long expectedVersion, Instant now) {
        return jdbc.update("update " + schema + "posts set content = ?, updated_at = ?, edit_count = edit_count + 1, "
                + "version = version + 1 where id = ? and post_type = 'SHARE' and publish_status = 'PUBLISHED' "
                + "and edit_count < 2 and version = ?", content, java.sql.Timestamp.from(now), id, expectedVersion);
    }

    public Optional<Map<String, Object>> shareEditState(String id) {
        return jdbc.queryForList("select edit_count, version from " + schema + "posts where id = ? and post_type = 'SHARE'", id)
                .stream().findFirst();
    }

    public List<String> mediaUrls(String id) {
        return jdbc.queryForList("select media_url from " + schema + "post_media_urls where post_id=? order by media_url", String.class, id);
    }

    public List<Map<String, Object>> attributes(String id) {
        return jdbc.query("select attribute_id,score from " + schema + "review_attribute_answers where review_post_id=? order by attribute_id",
                (rs, row) -> Map.<String,Object>of("attributeId", rs.getString(1), "score", rs.getInt(2)), id);
    }

    /** Batch-loads typed metadata for any place-linked posts among {@code ids}, keyed by post id. */
    public Map<String, Map<String, Object>> findTypedMetadataByIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyMap();
        }
        String placeholders = ids.stream().map(id -> "?").collect(Collectors.joining(", "));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select p.id, p.post_type, p.place_id, p.place_proposal_id, p.publish_status, p.published_at, "
                        + "r.author_score, coalesce(r.edit_count, p.edit_count) as effective_edits, "
                        + "coalesce(r.version, p.version) as effective_version "
                        + "from " + schema + "posts p "
                        + "left join " + schema + "review_data r on r.post_id = p.id "
                        + "where p.id in (" + placeholders + ") and p.post_type is not null",
                ids.toArray());
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String postId = (String) row.get("id");
            if (postId != null) {
                byId.put(postId, row);
            }
        }
        return byId;
    }

    /** Batch-loads review attribute answers for multiple review posts, ordered by attribute_id per review. */
    public Map<String, List<com.socialapp.post.dto.PostView.ReviewAttributeView>> attributesByReviewIds(List<String> reviewIds) {
        if (reviewIds == null || reviewIds.isEmpty()) {
            return Collections.emptyMap();
        }
        String placeholders = reviewIds.stream().map(id -> "?").collect(Collectors.joining(", "));
        Map<String, List<com.socialapp.post.dto.PostView.ReviewAttributeView>> grouped = new LinkedHashMap<>();
        jdbc.query(
                "select review_post_id, attribute_id, score from " + schema + "review_attribute_answers "
                        + "where review_post_id in (" + placeholders + ") order by review_post_id, attribute_id",
                rs -> {
                    String reviewId = rs.getString("review_post_id");
                    grouped.computeIfAbsent(reviewId, k -> new ArrayList<>())
                            .add(new com.socialapp.post.dto.PostView.ReviewAttributeView(
                                    rs.getString("attribute_id"),
                                    rs.getInt("score")));
                },
                reviewIds.toArray());
        return grouped;
    }

    /** Batch-checks which place IDs currently accept interactions (ACTIVE / TEMPORARILY_CLOSED). */
    public java.util.Set<String> interactivePlaceIds(java.util.Collection<String> placeIds) {
        if (placeIds == null || placeIds.isEmpty()) {
            return Collections.emptySet();
        }
        List<String> distinct = placeIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Collections.emptySet();
        }
        String placeholders = distinct.stream().map(id -> "?").collect(Collectors.joining(", "));
        List<String> found = jdbc.queryForList(
                "select id from " + schema + "places where id in (" + placeholders + ") "
                        + "and record_status = 'ACTIVE' and business_status in ('ACTIVE', 'TEMPORARILY_CLOSED')",
                String.class,
                distinct.toArray());
        return new java.util.HashSet<>(found);
    }

    /** Authors of REVIEWs published at the Place no later than {@code until}, each listed once. */
    public List<String> reviewAuthorsAt(String placeId, Instant until) {
        return jdbc.queryForList("select distinct author_id from " + schema + "posts where place_id=? and post_type='REVIEW' "
                + "and publish_status='PUBLISHED' and published_at<=? order by author_id", String.class,
                placeId, java.sql.Timestamp.from(until));
    }

    public List<FanpageReviewReplyResponse> fanpageReplies(String reviewId) {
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
                reviewId);
    }

    public Map<String, List<FanpageReviewReplyResponse>> fanpageRepliesByReviewIds(List<String> reviewIds) {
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

    public void enqueue(String id, String json) {
        jdbc.update("insert into " + schema + "post_outbox(event_id,event_type,aggregate_id,payload) values (?::uuid,'POST_CREATED',?,?::jsonb)",
                java.util.UUID.randomUUID().toString(), id, json);
    }
}
