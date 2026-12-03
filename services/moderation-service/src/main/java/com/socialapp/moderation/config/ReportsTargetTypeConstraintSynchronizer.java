package com.socialapp.moderation.config;

import com.socialapp.moderation.entity.ReportTargetType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Aligns PostgreSQL's Hibernate-generated {@code reports_target_type_check} constraint with
 * {@link ReportTargetType} on startup because Hibernate {@code ddl-auto=update} does not
 * alter existing CHECK constraints when new enum values are introduced.
 */
@Slf4j
@Component
public class ReportsTargetTypeConstraintSynchronizer implements ApplicationRunner {

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    private static final String CONSTRAINT_NAME = "reports_target_type_check";

    private final JdbcTemplate jdbcTemplate;
    private final String configuredDefaultSchema;

    public ReportsTargetTypeConstraintSynchronizer(
            JdbcTemplate jdbcTemplate,
            @Value("${spring.jpa.properties.hibernate.default_schema:}") String configuredDefaultSchema) {
        this.jdbcTemplate = jdbcTemplate;
        this.configuredDefaultSchema = configuredDefaultSchema;
    }

    @Override
    public void run(ApplicationArguments args) {
        synchronize();
    }

    public void synchronize() {
        String dbProduct = jdbcTemplate.execute((ConnectionCallback<String>) conn ->
                conn.getMetaData().getDatabaseProductName());
        if (dbProduct == null || !dbProduct.toLowerCase(Locale.ROOT).contains("postgresql")) {
            return;
        }

        String schema = resolveSchema();
        if (schema == null) {
            return;
        }

        Integer tableCount = jdbcTemplate.queryForObject(
                "select count(*) from information_schema.tables where table_schema = ? and table_name = 'reports'",
                Integer.class,
                schema);
        if (tableCount == null || tableCount == 0) {
            return;
        }

        List<CheckConstraint> existing = jdbcTemplate.query(
                """
                select con.conname, pg_get_constraintdef(con.oid) as def
                from pg_constraint con
                join pg_class rel on rel.oid = con.conrelid
                join pg_namespace nsp on nsp.oid = rel.relnamespace
                where nsp.nspname = ? and rel.relname = 'reports' and con.contype = 'c'
                """,
                (rs, rowNum) -> new CheckConstraint(rs.getString("conname"), rs.getString("def")),
                schema);

        List<CheckConstraint> targetTypeChecks = existing.stream()
                .filter(c -> c.definition() != null
                        && c.definition().toLowerCase(Locale.ROOT).contains("target_type"))
                .toList();

        boolean needsUpdate = targetTypeChecks.isEmpty()
                || targetTypeChecks.stream().anyMatch(c -> isMissingAnyEnumValue(c.definition()));
        if (!needsUpdate) {
            return;
        }

        String qualifiedTable = quoteIdentifier(schema) + ".reports";
        for (CheckConstraint constraint : targetTypeChecks) {
            if (constraint.name() != null && !constraint.name().isBlank()) {
                jdbcTemplate.execute("alter table " + qualifiedTable
                        + " drop constraint if exists " + quoteIdentifier(constraint.name()));
            }
        }
        jdbcTemplate.execute("alter table " + qualifiedTable
                + " add constraint " + CONSTRAINT_NAME
                + " check (target_type in (" + allowedSqlLiterals() + "))");
        log.info("Synchronized {}.reports target_type CHECK constraint for {} values",
                schema, ReportTargetType.values().length);
    }

    static String allowedSqlLiterals() {
        return Arrays.stream(ReportTargetType.values())
                .map(type -> "'" + type.name() + "'")
                .collect(Collectors.joining(", "));
    }

    static boolean isMissingAnyEnumValue(String definition) {
        if (definition == null) {
            return true;
        }
        for (ReportTargetType type : ReportTargetType.values()) {
            if (!definition.contains("'" + type.name() + "'")) {
                return true;
            }
        }
        return false;
    }

    private String resolveSchema() {
        String candidate = configuredDefaultSchema != null && !configuredDefaultSchema.isBlank()
                ? configuredDefaultSchema.trim()
                : jdbcTemplate.queryForObject("select current_schema()", String.class);
        if (candidate == null || !SAFE_IDENTIFIER.matcher(candidate).matches()) {
            log.warn("Skipping reports constraint sync for invalid schema identifier: {}", candidate);
            return null;
        }
        return candidate;
    }

    private static String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    record CheckConstraint(String name, String definition) {
    }
}
