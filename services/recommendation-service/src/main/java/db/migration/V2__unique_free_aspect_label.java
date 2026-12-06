package db.migration;

import com.socialapp.recommendation.analysis.AspectLabels;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Free aspects become unique by normalized label, so concurrent requests cannot create "nhạc" twice.
 *
 * <p>Written as a Java migration (plain JDBC, no PostgreSQL-only SQL) so the normalization is exactly
 * {@link AspectLabels#normalize} and the same code runs on PostgreSQL and on H2 in tests.
 *
 * <p>Steps: (1) add the column; (2) for each group of free aspects sharing a normalized label keep the smallest key
 * and repoint review_aspect / user_aspect_override to it, then delete the others; (3) add the unique index.
 * Official attributes keep a null normalized_label (their key is the attribute id).
 */
public class V2__unique_free_aspect_label extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute("alter table canonical_aspect add column normalized_label varchar(255)");
        }
        for (Map.Entry<String, List<String>> group : freeKeysByNormalizedLabel(connection).entrySet()) {
            List<String> keys = group.getValue();
            String survivor = keys.get(0);
            for (String duplicate : keys.subList(1, keys.size())) {
                repointReviewAspects(connection, duplicate, survivor);
                repointOverrides(connection, duplicate, survivor);
                update(connection, "delete from canonical_aspect where aspect_key = ?", duplicate);
            }
            collapseRepeatedMentions(connection, survivor);
            update(connection, "update canonical_aspect set normalized_label = ? where aspect_key = ?", group.getKey(), survivor);
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("create unique index uq_canonical_aspect_normalized_label on canonical_aspect(normalized_label)");
        }
    }

    /** Free aspects grouped by normalized label; keys inside a group are sorted so the survivor is deterministic. */
    private Map<String, List<String>> freeKeysByNormalizedLabel(Connection connection) throws SQLException {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "select aspect_key, label from canonical_aspect where official_attribute_id is null order by aspect_key")) {
            while (rows.next()) {
                groups.computeIfAbsent(AspectLabels.normalize(rows.getString(2)), label -> new ArrayList<>())
                        .add(rows.getString(1));
            }
        }
        return groups;
    }

    private void repointReviewAspects(Connection connection, String from, String to) throws SQLException {
        update(connection, "update review_aspect set aspect_key = ? where aspect_key = ?", to, from);
    }

    /** One mention per (review, aspect): when a review mentioned both spellings, keep one row with the mean sentiment. */
    private void collapseRepeatedMentions(Connection connection, String aspectKey) throws SQLException {
        Map<String, List<String[]>> byReview = new LinkedHashMap<>();
        try (PreparedStatement query = connection.prepareStatement(
                "select id, review_id, sentiment from review_aspect where aspect_key = ? order by review_id, id")) {
            query.setString(1, aspectKey);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    byReview.computeIfAbsent(rows.getString(2), id -> new ArrayList<>())
                            .add(new String[]{rows.getString(1), Double.toString(rows.getDouble(3))});
                }
            }
        }
        for (List<String[]> rows : byReview.values()) {
            if (rows.size() < 2) {
                continue;
            }
            double mean = rows.stream().mapToDouble(row -> Double.parseDouble(row[1])).average().orElseThrow();
            try (PreparedStatement keep = connection.prepareStatement("update review_aspect set sentiment = ? where id = ?")) {
                keep.setDouble(1, mean);
                keep.setString(2, rows.get(0)[0]);
                keep.executeUpdate();
            }
            for (String[] extra : rows.subList(1, rows.size())) {
                update(connection, "delete from review_aspect where id = ?", extra[0]);
            }
        }
    }

    /** A user who hid either spelling keeps the aspect hidden; otherwise the row just moves to the survivor. */
    private void repointOverrides(Connection connection, String from, String to) throws SQLException {
        Map<String, Boolean> hiddenByUser = new LinkedHashMap<>();
        try (PreparedStatement query = connection.prepareStatement(
                "select user_id, hidden from user_aspect_override where aspect_key = ?")) {
            query.setString(1, from);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    hiddenByUser.put(rows.getString(1), rows.getBoolean(2));
                }
            }
        }
        for (Map.Entry<String, Boolean> entry : hiddenByUser.entrySet()) {
            update(connection, "delete from user_aspect_override where user_id = ? and aspect_key = ?", entry.getKey(), from);
            boolean exists;
            try (PreparedStatement check = connection.prepareStatement(
                    "select hidden from user_aspect_override where user_id = ? and aspect_key = ?")) {
                check.setString(1, entry.getKey());
                check.setString(2, to);
                try (ResultSet rows = check.executeQuery()) {
                    exists = rows.next();
                    if (exists && rows.getBoolean(1)) {
                        continue; // already hidden on the survivor
                    }
                }
            }
            if (exists) {
                update(connection, "update user_aspect_override set hidden = ? where user_id = ? and aspect_key = ?",
                        entry.getValue(), entry.getKey(), to);
            } else {
                try (PreparedStatement insert = connection.prepareStatement(
                        "insert into user_aspect_override(user_id, aspect_key, hidden) values (?, ?, ?)")) {
                    insert.setString(1, entry.getKey());
                    insert.setString(2, to);
                    insert.setBoolean(3, entry.getValue());
                    insert.executeUpdate();
                }
            }
        }
    }

    private static void update(Connection connection, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setObject(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }
}
