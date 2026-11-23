package com.socialapp.post.repository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;

/** Idempotency-Key replay for typed-Post operations other than create (same post_idempotency table). */
@Repository
public class PostIdempotencyRepository {
    private final JdbcTemplate jdbc;
    private final String schema;

    public PostIdempotencyRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    public void lock(String key) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, key);
    }

    public Optional<Map<String, Object>> replay(String actor, String operation, String key) {
        return jdbc.queryForList("select request_hash, response_body::text as body from " + schema
                        + "post_idempotency where actor_id = ? and operation = ? and request_key = ?", actor, operation, key)
                .stream().findFirst();
    }

    public void remember(String actor, String operation, String key, String hash, String json) {
        jdbc.update("insert into " + schema + "post_idempotency(actor_id,operation,request_key,request_hash,response_status,response_body) "
                + "values (?, ?, ?, ?, 200, ?::jsonb)", actor, operation, key, hash, json);
    }
}
