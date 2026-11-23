package com.socialapp.post.repository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Audience of place-linked Posts: visibility upgrades and the Place page REVIEW list. */
@Repository
public class PostAudienceRepository {
    private final JdbcTemplate jdbc;
    private final String schema;

    public PostAudienceRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    public Optional<Map<String, Object>> lockTyped(String id) {
        return jdbc.queryForList("select id, author_id, privacy, post_type, place_id, publish_status from " + schema
                + "posts where id = ? and post_type is not null for update", id).stream().findFirst();
    }

    /** Visibility is not an edit: edit_count and version stay untouched. */
    public void updateVisibility(String id, String visibility, Instant now) {
        jdbc.update("update " + schema + "posts set privacy = ?, updated_at = ? where id = ?", visibility, Timestamp.from(now), id);
    }

    public boolean placeVisible(String placeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + schema
                + "places where id = ? and record_status = 'ACTIVE')", Boolean.class, placeId));
    }

    public long countPublishedReviews(String placeId) {
        Long count = jdbc.queryForObject("select count(*) from " + schema
                + "posts where place_id = ? and post_type = 'REVIEW' and publish_status = 'PUBLISHED'", Long.class, placeId);
        return count == null ? 0 : count;
    }

    public List<String> publishedReviewIds(String placeId, int limit, long offset) {
        return jdbc.queryForList("select id from " + schema + "posts where place_id = ? and post_type = 'REVIEW' "
                + "and publish_status = 'PUBLISHED' order by published_at desc, id desc limit ? offset ?", String.class,
                placeId, limit, offset);
    }
}
