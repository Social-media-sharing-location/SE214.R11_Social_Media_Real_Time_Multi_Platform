package com.socialapp.auth.config;

import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Makes the database the source of truth for "one ACTIVE account per phone number".
 * The service-level check alone lets two concurrent registrations both pass and both insert.
 * The schema is managed by Hibernate ddl-auto, which cannot express a partial unique index,
 * so the index is created here once the entity tables exist.
 */
@Component
@Slf4j
public class ActivePhoneUniqueIndex {

    public static final String NAME = "uk_accounts_active_phone";

    private final DataSource dataSource;

    // EntityManagerFactory is injected only to run after Hibernate has created the accounts table.
    public ActivePhoneUniqueIndex(DataSource dataSource, EntityManagerFactory entityManagerFactory) {
        this.dataSource = dataSource;
    }

    @PostConstruct
    void createIndex() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            if (!"PostgreSQL".equalsIgnoreCase(product)) {
                log.warn("Skipping {} on {}: partial unique indexes need PostgreSQL", NAME, product);
                return;
            }
        }
        // Fails startup if ACTIVE accounts already share a phone; clean those rows up before deploying.
        new JdbcTemplate(dataSource).execute("CREATE UNIQUE INDEX IF NOT EXISTS " + NAME
                + " ON accounts (phone) WHERE status = 'ACTIVE' AND phone IS NOT NULL");
    }
}
