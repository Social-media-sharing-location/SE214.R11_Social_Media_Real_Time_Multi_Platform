package com.socialapp.post.repository;

import com.socialapp.post.service.ReviewScoring;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Reads the source rows of the Place score; the formula itself lives in {@link ReviewScoring}. */
@Repository
public class PlaceScoreRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final String schema;

    public PlaceScoreRepository(JdbcTemplate jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
        this.schema = "\"" + schema.replace("\"", "\"\"") + "\".";
    }

    /** Every PUBLISHED REVIEW at the given Places, with its Community Rating count and mean. */
    public Map<String, List<ReviewScoring.ReviewInput>> publishedReviews(Collection<String> placeIds) {
        if (placeIds.isEmpty()) return Map.of();
        record Row(String placeId, ReviewScoring.ReviewInput input) {}
        var rows = jdbc.query("""
                select p.id, p.place_id, p.author_id, p.published_at, p.publish_status, r.author_score,
                       c.n, c.average
                from %1$sposts p
                join %1$sreview_data r on r.post_id = p.id
                cross join lateral (select count(*) as n, avg(score)::float8 as average
                                    from %1$scommunity_ratings where review_post_id = p.id) c
                where p.post_type = 'REVIEW' and p.publish_status = 'PUBLISHED' and p.place_id in (:places)
                """.formatted(schema), new MapSqlParameterSource("places", placeIds),
                (rs, i) -> new Row(rs.getString("place_id"), new ReviewScoring.ReviewInput(rs.getString("id"),
                        rs.getString("author_id"), rs.getTimestamp("published_at").toInstant(), rs.getString("publish_status"),
                        rs.getInt("author_score"), rs.getInt("n"),
                        rs.getObject("average") == null ? null : rs.getDouble("average"))));
        return rows.stream().collect(Collectors.groupingBy(Row::placeId, HashMap::new,
                Collectors.mapping(Row::input, Collectors.toList())));
    }
}
