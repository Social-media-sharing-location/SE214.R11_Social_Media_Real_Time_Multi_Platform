package com.socialapp.post.repository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Audience of place-linked Posts: visibility upgrades and the Place post list (PB-02 listPlacePosts). */
@Repository
public class PostAudienceRepository {
    private final JdbcTemplate jdbc;
    private final String schema;

    public PostAudienceRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    /** Locks the Post; effective_version is the version clients send as expectedVersion (REVIEW: review_data). */
    public Optional<Map<String, Object>> lockTyped(String id) {
        return jdbc.queryForList("select p.id, p.author_id, p.privacy, p.post_type, p.place_id, p.publish_status, "
                + "coalesce(r.version, p.version) as effective_version, l.record_status, l.business_status from "
                + schema + "posts p left join " + schema + "review_data r on r.post_id = p.id left join "
                + schema + "places l on l.id = p.place_id where p.id = ? and p.post_type is not null for update of p", id)
                .stream().findFirst();
    }

    /** Visibility is not an edit: edit counts stay, but the version moves so stale expectedVersion values fail. */
    public void upgradeVisibility(String id, String visibility, Instant now) {
        jdbc.update("update " + schema + "posts set privacy = ?, version = version + 1, updated_at = ? where id = ?",
                visibility, Timestamp.from(now), id);
        jdbc.update("update " + schema + "review_data set version = version + 1 where post_id = ?", id);
    }

    public boolean placeVisible(String placeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + schema
                + "places where id = ? and record_status = 'ACTIVE')", Boolean.class, placeId));
    }

    public long countPublished(String placeId) {
        Long count = jdbc.queryForObject("select count(*) from " + schema
                + "posts where place_id = ? and post_type is not null and publish_status = 'PUBLISHED'", Long.class, placeId);
        return count == null ? 0 : count;
    }

    /** Published SHARE and REVIEW Posts at the Place, newest first. */
    public List<Map<String, Object>> published(String placeId, int limit, long offset) {
        return jdbc.queryForList("select id, author_id, privacy, post_type, place_id, content from " + schema
                + "posts where place_id = ? and post_type is not null and publish_status = 'PUBLISHED' "
                + "order by published_at desc, id desc limit ? offset ?", placeId, limit, offset);
    }
}
