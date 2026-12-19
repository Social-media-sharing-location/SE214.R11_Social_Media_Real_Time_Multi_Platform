package com.socialapp.post.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.controller.PostController;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.socialapp.common.enums.Privacy;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.post.client.FanpageAmenitiesClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.entity.Post;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.PostRepository;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.hibernate.SessionFactory;
import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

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
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(migrationCount());
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            var seedJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
            assertThat(seedJdbc.queryForList("select id from " + schema + ".categories order by id", String.class))
                    .containsExactly("cafe", "fashion-store", "restaurant-food");
            assertThat(seedJdbc.queryForList("select id from " + schema + ".areas order by display_order, id", String.class))
                    .containsExactly(
                            "hcm-quan-1", "hcm-quan-3", "hcm-quan-5", "hcm-quan-10",
                            "hcm-binh-thanh", "hcm-phu-nhuan", "hcm-thu-duc",
                            "hn-hoan-kiem", "hn-hai-ba-trung", "hn-dong-da", "hn-cau-giay",
                            "dl-da-lat", "dn-hai-chau");
            try (var factory = hibernate(schema, "validate"); var session = factory.openSession()) {
                assertThat(session.createQuery("from Post", Post.class).list()).isEmpty();
            }
            execute(schema, "insert into categories(id, name) values ('food', 'Food')");
            execute(schema, "insert into places(id, name, primary_category_id) values ('branch-a', 'Branch A', 'food')");
            execute(schema, "insert into places(id, name, primary_category_id, price_level, area_id) values ('branch-priced', 'Branch Priced', 'food', 'MODERATE', 'hcm-quan-1')");
            assertRejected(schema, "23514", "insert into places(id,name,primary_category_id,price_level) values ('bad-price','Bad','food','FREE')");
            assertRejected(schema, "23503", "insert into places(id,name,primary_category_id,area_id) values ('bad-area','Bad','food','unknown-area')");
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
            assertRejected(schema, "23514", "insert into fanpage_review_replies(id,review_post_id,place_id,fanpage_id,responder_user_id,content) values ('rep-bad','review','branch-a','fp-a','mgr-a','   ')");
            execute(schema, "insert into fanpage_review_replies(id,review_post_id,place_id,fanpage_id,responder_user_id,content) values ('rep-1','review','branch-a','fp-a','mgr-a','Thank you!')");
            execute(schema, "delete from posts where id='review'");
            assertThat(seedJdbc.queryForObject("select count(*) from " + schema + ".fanpage_review_replies", Integer.class)).isZero();
            assertRejected(schema, "23505", "insert into review_creation_ledger(author_id,place_id,review_post_id) values ('author','branch-a','review')");
        });
    }

    @Test
    void mediaQueryCannotUseAnotherAuthorsPublicPostToGrantAccess() throws Exception {
        inSchema(schema -> {
            flyway(schema,false).migrate();
            try(var factory=hibernate(schema,"validate");var session=factory.openSession()) {
                var tx=session.beginTransaction();
                String url="/api/media/private-id/content/image.png";
                session.persist(Post.builder().id("private-post").authorId("alice").privacy(Privacy.FRIENDS).mediaUrls(List.of(url)).build());
                session.persist(Post.builder().id("forged-public").authorId("mallory").privacy(Privacy.PUBLIC).mediaUrls(List.of(url)).build());
                tx.commit();session.clear();
                var repository=new JpaRepositoryFactory(session).getRepository(PostRepository.class);
                var users=mock(UserServiceClient.class);
                var service=new PostService(repository, null, users, null);
                var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
                when(relationships.get(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                        .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));
                when(relationships.get("alice", "friend"))
                        .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
                org.springframework.test.util.ReflectionTestUtils.setField(service, "typedRelationships", relationships);
                assertThat(service.canReadMedia(url,"alice","stranger")).isFalse();
                assertThat(service.canReadMedia(url,"alice","")).isFalse();
                assertThat(service.canReadMedia(url,"alice","friend")).isTrue();
            }
        });
    }

    @Test
    void visiblePlaceCoverImageAllowsGuestAndAuthenticatedReadWhileArchivedPlaceDenies() throws Exception {
        inSchema(schema -> {
            flyway(schema, false).migrate();
            String activeCover = "/api/media/place-active/content/media.jpg";
            String archivedCover = "/api/media/place-archived/content/media.jpg";
            execute(schema, """
                    insert into places(id, name, primary_category_id, cover_image_url, business_status, record_status)
                    values ('p-cover-active', 'Active Cafe', 'cafe', '/api/media/place-active/content/media.jpg', 'ACTIVE', 'ACTIVE'),
                           ('p-cover-archived', 'Archived Cafe', 'cafe', '/api/media/place-archived/content/media.jpg', 'ACTIVE', 'ARCHIVED')
                    """);
            try (var factory = hibernate(schema, "validate"); var session = factory.openSession()) {
                var repository = new JpaRepositoryFactory(session).getRepository(PostRepository.class);
                var service = new PostService(repository, null, mock(UserServiceClient.class), null);
                assertThat(service.canReadMedia(activeCover, "proposer", "other-user")).isTrue();
                assertThat(service.canReadMedia(activeCover, "proposer", "")).isTrue();
                assertThat(service.canReadMedia(archivedCover, "proposer", "other-user")).isFalse();
                assertThat(service.canReadMedia(archivedCover, "proposer", "")).isFalse();
            }
        });
    }

    @Test
    void legacyMediaRewritePointsEveryPostAtTheProtectedUrl() throws Exception {
        inSchema(schema -> {
            flyway(schema,false).migrate();
            String legacy="http://storage.test/social-media/POST/alice/u-photo.png";
            String url="/api/media/m-1/content/media.png";
            try(var factory=hibernate(schema,"validate");var session=factory.openSession()) {
                var tx=session.beginTransaction();
                session.persist(Post.builder().id("friends-post").authorId("alice").privacy(Privacy.FRIENDS).mediaUrls(List.of(legacy)).build());
                session.persist(Post.builder().id("second-post").authorId("alice").privacy(Privacy.FRIENDS)
                        .mediaUrls(List.of(legacy,"https://storage.test/other.png")).build());
                tx.commit();session.clear();
                var repository=new JpaRepositoryFactory(session).getRepository(PostRepository.class);
                var users=mock(UserServiceClient.class);
                var service=new PostService(repository, null, users, null);
                var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
                when(relationships.get(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                        .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));
                when(relationships.get("alice", "friend"))
                        .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
                org.springframework.test.util.ReflectionTestUtils.setField(service, "typedRelationships", relationships);
                tx=session.beginTransaction();
                assertThat(service.rewriteMediaReference(legacy,url)).isEqualTo(2);
                tx.commit();session.clear();
                assertThat(repository.findById("friends-post").orElseThrow().getMediaUrls()).containsExactly(url);
                assertThat(repository.findById("second-post").orElseThrow().getMediaUrls())
                        .containsExactlyInAnyOrder(url,"https://storage.test/other.png");
                assertThat(service.canReadMedia(url,"alice","friend")).isTrue();
                assertThat(service.canReadMedia(url,"alice","stranger")).isFalse();
                assertThat(service.canReadMedia(legacy,"alice","friend")).isFalse();
                tx=session.beginTransaction();
                assertThat(service.rewriteMediaReference(legacy,url)).isZero();
                tx.commit();
            }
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
            assertThat(flyway(schema, true).migrate().migrationsExecuted).isEqualTo(migrationCount() - 1);
            assertThat(flyway(schema, false).migrate().migrationsExecuted).isZero();

            try (var factory = hibernate(schema, "validate"); var session = factory.openSession()) {
                var repository = new JpaRepositoryFactory(session).getRepository(PostRepository.class);
                assertThat(repository.isPlaceLinked("PUBLIC")).isFalse();
                var users = mock(UserServiceClient.class);
                var service = new PostService(repository, null, users, null);
                var relationships = mock(com.socialapp.post.client.PostRelationshipClient.class);
                when(relationships.get(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                        .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, false));
                when(relationships.get("author", "friend"))
                        .thenReturn(new com.socialapp.post.client.PostRelationshipClient.Relationship(false, true));
                org.springframework.test.util.ReflectionTestUtils.setField(service, "typedRelationships", relationships);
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

            // V11: the Hibernate-made legacy table has comment_count/reaction_count NOT NULL without a default.
            // A place-linked REVIEW insert (same column list as PlaceLinkedPostRepository.insert) omits the
            // counters, so it only succeeds once V11 has restored the defaults. A REVIEW keeps edit_count null
            // (ck_posts_typed); its edits are counted in review_data.
            execute(schema, "insert into places(id, name, primary_category_id) values ('legacy-place', 'Legacy Cafe', 'cafe')");
            execute(schema, "insert into posts(id,author_id,content,privacy,post_type,place_id,place_proposal_id,publish_status,published_at,edit_count,version,created_at,updated_at) "
                    + "values ('legacy-review','author','Quiet place','PUBLIC','REVIEW','legacy-place',null,'PUBLISHED',now(),null,1,now(),now())");
            var counters = new JdbcTemplate(new DriverManagerDataSource(url, user, password)).queryForMap(
                    "select comment_count, reaction_count, share_count, pinned from " + schema + ".posts where id='legacy-review'");
            assertThat(counters).containsEntry("comment_count", 0).containsEntry("reaction_count", 0)
                    .containsEntry("share_count", 0).containsEntry("pinned", false);
        });
    }

    @Test
    void placeDetailKeepsPhysicalBranchesDistinctAndClosedPlacesReadable() throws Exception {
        inSchema(schema -> {
            flyway(schema, false).migrate();
            execute(schema, "insert into categories(id, name) values ('food','Food'), ('study','Study')");
            execute(schema, """
                    insert into places(id, name, primary_category_id, address, latitude, longitude, business_status, record_status)
                    values ('a','Cafe','food','Address A',10.5,106.5,'ACTIVE','ACTIVE'),
                           ('b','Cafe','food','Address B',null,null,'PERMANENTLY_CLOSED','ACTIVE'),
                           ('hidden','Cafe','food','Address C',null,null,'ACTIVE','ARCHIVED')
                    """);
            execute(schema, "insert into place_secondary_categories values ('a','study')");
            execute(schema, "insert into place_secondary_categories values ('b','study')");
            execute(schema, "insert into places(id, name, primary_category_id, address) values ('literal','Cafe 100%', 'food', 'Percent Street')");
            var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
            var fanpageAmenities = mock(FanpageAmenitiesClient.class);
            when(fanpageAmenities.getPlacesByAmenities(List.of("wifi")))
                    .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(List.of("wifi"), List.of("a", "hidden")));
            when(fanpageAmenities.getPlacesByAmenities(List.of("unknown-amenity")))
                    .thenThrow(new BadRequestException("Unsupported amenity ID"));
            var mvc = MockMvcBuilders.standaloneSetup(new PlaceController(new PlaceQueryService(
                            new PlaceReadRepository(jdbc, schema), fanpageAmenities), new com.fasterxml.jackson.databind.ObjectMapper()))
                    .setControllerAdvice(new GlobalExceptionHandler()).build();

            mvc.perform(get("/api/places/a")).andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"success":true,"message":"OK","data":{"id":"a","name":"Cafe","primaryCategoryId":"food",
                            "secondaryCategoryIds":["study"],"businessStatus":"ACTIVE","recordStatus":"ACTIVE",
                            "location":{"address":"Address A","latitude":10.5,"longitude":106.5}}}
                            """));
            mvc.perform(get("/api/places/b")).andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"data":{"id":"b","secondaryCategoryIds":["study"],"businessStatus":"PERMANENTLY_CLOSED",
                            "location":{"address":"Address B","latitude":null,"longitude":null}}}
                            """));
            mvc.perform(get("/api/places/hidden")).andExpect(status().isNotFound());
            mvc.perform(get("/api/places/missing")).andExpect(status().isNotFound());
            mvc.perform(get("/api/places").param("q", "Cafe").param("categoryId", "study").param("page", "0").param("size", "1"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.content.length()").value(1))
                    .andExpect(jsonPath("$.data.content[0].id").value("a"))
                    .andExpect(jsonPath("$.data.totalElements").value(2))
                    .andExpect(jsonPath("$.data.page").value(0)).andExpect(jsonPath("$.data.size").value(1));
            mvc.perform(get("/api/places").param("q", "Cafe").param("categoryId", "study").param("page", "1").param("size", "1"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.content[0].id").value("b"))
                    .andExpect(jsonPath("$.data.totalPages").value(2)).andExpect(jsonPath("$.data.last").value(true));
            mvc.perform(get("/api/places").param("q", "%")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.content.length()").value(1))
                    .andExpect(jsonPath("$.data.content[0].id").value("literal"));
            mvc.perform(get("/api/places").param("minRating", "4"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
            mvc.perform(get("/api/places").param("minRating", "0"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
            mvc.perform(get("/api/places").param("attributeIds", "study"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
            mvc.perform(get("/api/places").param("attributeIds", "drink-quality"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
            mvc.perform(get("/api/places").param("amenityIds", "wifi"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1))
                    .andExpect(jsonPath("$.data.content[0].id").value("a"));
            mvc.perform(get("/api/places").param("amenityIds", "unknown-amenity"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
            mvc.perform(get("/api/places").param("priceLevels", "BUDGET"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
            mvc.perform(get("/api/places").param("priceLevels", "INVALID"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
            mvc.perform(get("/api/places").param("areaIds", "hcm-quan-1"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
            mvc.perform(get("/api/places").param("areaIds", "missing"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
            mvc.perform(get("/api/places").param("branch", "district-1")).andExpect(status().isBadRequest());
            mvc.perform(get("/api/places").param("q", "Cafe").param("q", "Food"))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/api/places").param("page", "0").param("size", "101"))
                    .andExpect(status().isBadRequest());

            try {
                CurrentUserContext.setForTests("operator", List.of("ADMIN"));
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/places/a")
                                .contentType("application/json").content("""
                                        {"name":"Cafe Renamed","primaryCategoryId":"food","secondaryCategoryIds":[],
                                         "businessStatus":"TEMPORARILY_CLOSED","location":{"address":"New Address","latitude":10.6,"longitude":106.6},
                                         "priceLevel":"MODERATE","areaId":"hcm-quan-1"}
                                        """))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Cafe Renamed"))
                        .andExpect(jsonPath("$.data.secondaryCategoryIds.length()").value(0))
                        .andExpect(jsonPath("$.data.businessStatus").value("TEMPORARILY_CLOSED"))
                        .andExpect(jsonPath("$.data.location.latitude").value(10.6))
                        .andExpect(jsonPath("$.data.priceLevel").value("MODERATE"))
                        .andExpect(jsonPath("$.data.area.id").value("hcm-quan-1"));
            } finally {
                CurrentUserContext.clearForTests();
            }
            try {
                CurrentUserContext.setForTests("ordinary-user", List.of("USER"));
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/places/a")
                                .contentType("application/json").content("{\"name\":\"Forbidden edit\"}"))
                        .andExpect(status().isForbidden());
            } finally {
                CurrentUserContext.clearForTests();
            }
            try {
                CurrentUserContext.setForTests("operator", List.of("ADMIN"));
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/places/a")
                                .contentType("application/json").content("{\"name\":\"Must not persist\",\"businessStatus\":\"RELOCATED\"}"))
                        .andExpect(status().isBadRequest());
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/places/a")
                                .contentType("application/json").content("{\"unknownField\":\"value\"}"))
                        .andExpect(status().isBadRequest());
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/places/a")
                                .contentType("application/json").content("{\"location\":{\"address\":\"A\",\"latitude\":91,\"longitude\":0}}"))
                        .andExpect(status().isBadRequest());
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/places/a")
                                .contentType("application/json").content("{\"secondaryCategoryIds\":[\"food\"]}"))
                        .andExpect(status().isBadRequest());
                mvc.perform(get("/api/places/a")).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.name").value("Cafe Renamed"))
                        .andExpect(jsonPath("$.data.priceLevel").value("MODERATE"))
                        .andExpect(jsonPath("$.data.area.id").value("hcm-quan-1"));
            } finally {
                CurrentUserContext.clearForTests();
            }
        });
    }

    @Test
    void legacyPutGuardReadsStoredTypeFromPostgres() throws Exception {
        inSchema(schema -> {
            flyway(schema, false).migrate();
            execute(schema, "insert into categories(id,name) values ('food','Food')");
            execute(schema, "insert into places(id,name,primary_category_id) values ('place','Place','food')");
            execute(schema, """
                    insert into posts(id,author_id,privacy,post_type,place_id,publish_status,published_at,version,edit_count)
                    values ('typed','author','PUBLIC','SHARE','place','PUBLISHED',now(),1,0)
                    """);
            try (var factory = hibernate(schema, "validate"); var session = factory.openSession()) {
                var repository = new JpaRepositoryFactory(session).getRepository(PostRepository.class);
                assertThat(repository.isPlaceLinked("typed")).isTrue();
                var service = new PostService(repository, null, null, null);
                var mvc = MockMvcBuilders.standaloneSetup(new PostController(service, new ObjectMapper(), null))
                        .setControllerAdvice(new GlobalExceptionHandler(), new com.socialapp.post.controller.PostPayloadExceptionHandler()).build();
                var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/posts/typed")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Must not persist\"}");
                try {
                    CurrentUserContext.setForTests("author", List.of("USER"));
                    mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());
                } finally {
                    CurrentUserContext.clearForTests();
                }
                session.clear();
                assertThat(repository.findById("typed").orElseThrow().getContent()).isNull();
            }
        });
    }

    /** Counts versioned migrations so adding V5, V6, ... does not break these assertions. */
    private static int migrationCount() throws java.io.IOException {
        return new org.springframework.core.io.support.PathMatchingResourcePatternResolver()
                .getResources("classpath:db/migration/V*__*.sql").length;
    }

    private Flyway flyway(String schema, boolean baseline) {
        return Flyway.configure().dataSource(url, user, password).defaultSchema(schema)
                .baselineVersion("1").baselineOnMigrate(baseline).load();
    }

    @Test
    void v5UpgradePreservesExistingPendingPostsAndAllowsDurableJob() throws Exception {
        inSchema(schema -> {
            Flyway.configure().dataSource(url, user, password).defaultSchema(schema).target("4").load().migrate();
            execute(schema, "insert into place_proposals(id,proposer_id,name,primary_category_id) values ('p','author','Cafe','cafe')");
            execute(schema, "insert into posts(id,author_id,privacy,post_type,place_proposal_id,publish_status,edit_count,version) values ('pending','author','FRIENDS','SHARE','p','PENDING_PLACE',0,1)");
            assertThat(flyway(schema, false).migrate().migrationsExecuted).isEqualTo(migrationCount() - 4);
            var jdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
            assertThat(jdbc.queryForObject("select publish_status from " + schema + ".posts where id='pending'", String.class)).isEqualTo("PENDING_PLACE");
            assertThat(jdbc.queryForObject("select privacy from " + schema + ".posts where id='pending'", String.class)).isEqualTo("FRIENDS");
            execute(schema, "insert into proposal_post_jobs(proposal_id,decision,actor_id,reason) values ('p','REJECT','admin','Rejected')");
            assertRejected(schema, "23505", "insert into proposal_post_jobs(proposal_id,decision,actor_id,reason) values ('p','REJECT','admin','Duplicate')");
            assertThat(flyway(schema, false).migrate().migrationsExecuted).isZero();
        });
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
