package com.socialapp.post.service;

import com.socialapp.common.enums.Privacy;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PostRepository;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.hibernate.SessionFactory;
import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Opt-in test against a disposable PostgreSQL database. Each case owns its schema. */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PostMigrationPostgresTest {
    private final String url = System.getenv("POST_TEST_POSTGRES_URL");
    private final String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
    private final String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");

    @Test
    void cleanDatabaseRunsBothMigrationsAndEnforcesConstraints() throws Exception {
        inSchema(schema -> {
            var flyway = flyway(schema, false);
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            try (var factory = hibernate(schema, "validate"); var session = factory.openSession()) {
                assertThat(session.createQuery("from Post", Post.class).list()).isEmpty();
            }
            execute(schema, "insert into categories(id, name) values ('food', 'Food')");
            execute(schema, "insert into places(id, name, primary_category_id) values ('branch-a', 'Branch A', 'food')");
            execute(schema, "insert into place_proposals(id, proposer_id, name, primary_category_id) values ('proposal-a', 'author', 'Branch B', 'food')");
            assertRejected(schema, "23514", "insert into posts(id,author_id,privacy,post_type,place_id,place_proposal_id,publish_status,version) values ('both','author','PUBLIC','REVIEW','branch-a','proposal-a','PENDING_PLACE',1)");
            assertRejected(schema, "23503", "insert into places(id,name,primary_category_id) values ('bad','Bad','missing')");
            execute(schema, "insert into posts(id,author_id,privacy,post_type,place_id,publish_status,published_at,version) values ('review','author','PUBLIC','REVIEW','branch-a','PUBLISHED',now(),1)");
            assertRejected(schema, "23514", "insert into review_data(post_id,author_score) values ('review',6)");
            execute(schema, "insert into review_data(post_id,author_score) values ('review',5)");
            execute(schema, "insert into community_ratings(review_post_id,rater_id,score) values ('review','viewer',4)");
            assertRejected(schema, "23505", "insert into community_ratings(review_post_id,rater_id,score) values ('review','viewer',5)");
            execute(schema, "insert into post_idempotency(actor_id,operation,request_key,request_hash) values ('author','create','key','hash')");
            assertRejected(schema, "23505", "insert into post_idempotency(actor_id,operation,request_key,request_hash) values ('author','create','key','other-hash')");
            execute(schema, "insert into review_creation_ledger(author_id,place_id,review_post_id) values ('author','branch-a','review')");
            execute(schema, "delete from posts where id='review'");
            assertRejected(schema, "23505", "insert into review_creation_ledger(author_id,place_id,review_post_id) values ('author','branch-a','review')");
        });
    }

    @Test
    void legacyUpgradePreservesRowsAndViewerRules() throws Exception {
        inSchema(schema -> {
            // Generate the starting schema from the unchanged legacy JPA mapping, not V1 SQL.
            try (var factory = hibernate(schema, "update"); var session = factory.openSession()) {
                var tx = session.beginTransaction();
                for (var privacy : Privacy.values()) {
                    session.persist(Post.builder().id(privacy.name()).authorId("author").content("old post")
                            .privacy(privacy).mediaUrls(List.of("https://media.test/legacy.jpg"))
                            .customAudienceUserIds(privacy == Privacy.CUSTOM ? List.of("allowed") : List.of())
                            .taggedUserIds(List.of("tagged")).pinned(true).shareCount(3).build());
                }
                tx.commit();
            }
            assertThatThrownBy(() -> flyway(schema, false).migrate()).isInstanceOf(FlywayException.class);
            assertThat(flyway(schema, true).migrate().migrationsExecuted).isEqualTo(1);
            assertThat(flyway(schema, false).migrate().migrationsExecuted).isZero();

            try (var factory = hibernate(schema, "validate"); var session = factory.openSession()) {
                var repository = new JpaRepositoryFactory(session).getRepository(PostRepository.class);
                var users = mock(UserServiceClient.class);
                when(users.getFriendIds("author")).thenReturn(List.of("friend"));
                var service = new PostService(repository, null, users, null, null, null);
                assertThat(repository.count()).isEqualTo(4);
                for (var privacy : Privacy.values()) {
                    var post = service.getVisiblePost(privacy.name(), "author");
                    assertThat(post.getId()).isEqualTo(privacy.name());
                    assertThat(post.getAuthorId()).isEqualTo("author");
                    assertThat(post.getPrivacy()).isEqualTo(privacy);
                    assertThat(post.getContent()).isEqualTo("old post");
                    assertThat(post.getMediaUrls()).containsExactly("https://media.test/legacy.jpg");
                    assertThat(post.getTaggedUserIds()).containsExactly("tagged");
                    assertThat(post.isPinned()).isTrue();
                    assertThat(post.getShareCount()).isEqualTo(3);
                    assertThat(post.getCreatedAt()).isNotNull();
                }
                assertThat(service.getVisiblePost("PUBLIC", "stranger")).isNotNull();
                assertThat(service.getVisiblePost("FRIENDS", "friend")).isNotNull();
                assertThat(service.getVisiblePost("CUSTOM", "allowed").getCustomAudienceUserIds()).containsExactly("allowed");
                for (var id : List.of("PRIVATE", "CUSTOM", "FRIENDS")) {
                    assertThatThrownBy(() -> service.getVisiblePost(id, "stranger"))
                            .isInstanceOf(ResourceNotFoundException.class);
                }
            }
            try (var connection = DriverManager.getConnection(url, user, password)) {
                connection.setSchema(schema);
                try (var statement = connection.createStatement(); var rows = statement.executeQuery(
                        "select count(*) from posts where post_type is null and place_id is null and place_proposal_id is null and publish_status is null")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isEqualTo(4);
                }
            }
        });
    }

    private Flyway flyway(String schema, boolean baseline) {
        return Flyway.configure().dataSource(url, user, password).defaultSchema(schema)
                .baselineVersion("1").baselineOnMigrate(baseline).load();
    }

    private SessionFactory hibernate(String schema, String ddl) {
        return new Configuration().addAnnotatedClass(Post.class)
                .setPhysicalNamingStrategy(new CamelCaseToUnderscoresNamingStrategy())
                .setProperty("hibernate.connection.url", url)
                .setProperty("hibernate.connection.username", user)
                .setProperty("hibernate.connection.password", password)
                .setProperty("hibernate.default_schema", schema)
                .setProperty("hibernate.hbm2ddl.auto", ddl)
                .buildSessionFactory();
    }

    private void assertRejected(String schema, String state, String sql) {
        assertThatThrownBy(() -> execute(schema, sql)).isInstanceOfSatisfying(SQLException.class,
                failure -> assertThat(failure.getSQLState()).isEqualTo(state));
    }

    private void execute(String schema, String sql) throws SQLException {
        try (var connection = DriverManager.getConnection(url, user, password); var statement = connection.createStatement()) {
            connection.setSchema(schema);
            statement.execute(sql);
        }
    }

    private void inSchema(SchemaTest test) throws Exception {
        var schema = "post_test_" + UUID.randomUUID().toString().replace("-", "");
        execute("public", "create schema " + schema);
        try {
            test.run(schema);
        } finally {
            execute("public", "drop schema " + schema + " cascade");
        }
    }

    @FunctionalInterface
    private interface SchemaTest {
        void run(String schema) throws Exception;
    }
}
