package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAmenitiesClient;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.repository.PlaceReadRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tìm Place theo TÊN hoặc ĐỊA CHỈ trên PostgreSQL thật (FR-07, AT-38). */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PlaceSearchPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String schema;
    private FanpageAmenitiesClient fanpageAmenities;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "place_search_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
        fanpageAmenities = mock(FanpageAmenitiesClient.class);
        when(fanpageAmenities.getPlacesByAmenities(anyList()))
                .thenAnswer(inv -> new FanpageAmenitiesClient.PlacesByAmenitiesResponse(inv.getArgument(0), List.of()));
        mvc = MockMvcBuilders.standaloneSetup(new PlaceController(
                        new PlaceQueryService(new PlaceReadRepository(jdbc, schema), fanpageAmenities), mapper))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        seed();
    }

    @AfterEach
    void cleanup() {
        admin.execute("drop schema if exists " + schema + " cascade");
    }

    private void seed() {
        jdbc.update("insert into categories(id, name) values ('study', 'Học tập'), ('bakery', 'Bánh mì')");
        jdbc.update("""
                insert into places(id, name, primary_category_id, address, latitude, longitude, business_status, record_status)
                values ('hl-loi', 'Highlands Coffee', 'cafe', '86 Lê Lợi, Quận 1, TP.HCM', 10.77, 106.70, 'ACTIVE', 'ACTIVE'),
                       ('hl-hue', 'Highlands Coffee', 'cafe', '12 Nguyễn Huệ, Quận 1, TP.HCM', 10.774, 106.703, 'ACTIVE', 'ACTIVE'),
                       ('muoi', 'Cà Phê Muối Chú Long', 'cafe', '25 Đường 3 Tháng 2, Đà Lạt', null, null, 'TEMPORARILY_CLOSED', 'ACTIVE'),
                       ('closed', 'Tiệm Bánh Đà Lạt', 'restaurant-food', '1 Phan Đình Phùng, Đà Lạt', null, null, 'PERMANENTLY_CLOSED', 'ACTIVE'),
                       ('merged', 'Highlands Coffee cũ', 'cafe', '86 Lê Lợi, Quận 1, TP.HCM', null, null, 'ACTIVE', 'MERGED'),
                       ('archived', 'Cà Phê Muối lưu trữ', 'cafe', 'Đà Lạt', null, null, 'ACTIVE', 'ARCHIVED'),
                       ('no-address', 'Quán Không Địa Chỉ', 'restaurant-food', null, null, null, 'ACTIVE', 'ACTIVE'),
                       ('underscore', 'Shop A_B', 'fashion-store', 'Phố Huế, Hà Nội', null, null, 'ACTIVE', 'ACTIVE')
                """);
        jdbc.update("insert into place_secondary_categories(place_id, category_id) values ('hl-loi', 'study'), ('hl-loi', 'bakery')");
        jdbc.update("insert into place_proposals(id, proposer_id, name, primary_category_id, address) "
                + "values ('pending', 'alice', 'Highlands Coffee Chờ Duyệt', 'cafe', '86 Lê Lợi')");
        // Nội dung SHARE/REVIEW chứa từ khóa không được làm Place khớp: search không đọc content.
        jdbc.update("""
                insert into posts(id, author_id, content, privacy, post_type, place_id, publish_status, published_at, edit_count, version)
                values ('share', 'bob', 'Bánh mì Phượng ngon nhất phố', 'PUBLIC', 'SHARE', 'hl-hue', 'PUBLISHED', now(), 0, 1),
                       ('review', 'bob', 'Không gian yên tĩnh học bài', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', now(), null, 1)
                """);
    }

    private JsonNode search(String... params) throws Exception {
        var request = get("/api/places");
        for (int i = 0; i < params.length; i += 2) request = request.param(params[i], params[i + 1]);
        var body = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(body).get("data");
    }

    private List<String> ids(String query) throws Exception {
        var ids = new ArrayList<String>();
        search("q", query).get("content").forEach(place -> ids.add(place.get("id").asText()));
        return ids;
    }

    @ParameterizedTest(name = "[{index}] q=\"{0}\"")
    @CsvSource(delimiter = '|', textBlock = """
            highlands                 | hl-hue,hl-loi
            HIGHLANDS COFFEE          | hl-hue,hl-loi
            lê lợi                    | hl-loi
            LÊ LỢI                    | hl-loi
            le loi                    | hl-loi
            ca phe muoi               | muoi
            CÀ PHÊ                    | muoi
            đà lạt                    | closed,muoi
            DA LAT                    | closed,muoi
            highlands lê lợi          | hl-loi
            Lợi Highlands             | hl-loi
            highlands nguyen hue      | hl-hue
            quận 1                    | hl-hue,hl-loi
            không địa chỉ             | no-address
            A_B                       | underscore
            hà nội                    | underscore
            """)
    void matchesNameOrAddressIgnoringCaseAndVietnameseAccents(String query, String expected) throws Exception {
        assertThat(ids(query)).containsExactly(expected.split(","));
    }

    @Test
    void decomposedUnicodeQueryMatchesPrecomposedData() throws Exception {
        String decomposed = Normalizer.normalize("Cà Phê Muối", Normalizer.Form.NFD);
        assertThat(decomposed).isNotEqualTo("Cà Phê Muối");
        assertThat(ids(decomposed)).containsExactly("muoi");
        assertThat(ids("ca phe　muoi")).containsExactly("muoi");
    }

    @Test
    void onlyVisiblePlacesAreReturnedAndClosedBranchesStayReadable() throws Exception {
        assertThat(ids("Highlands Coffee")).doesNotContain("merged", "pending");
        assertThat(ids("lưu trữ")).isEmpty();
        assertThat(ids("chờ duyệt")).isEmpty();
        var closed = search("q", "tiệm bánh").get("content");
        assertThat(closed).hasSize(1);
        assertThat(closed.get(0).get("businessStatus").asText()).isEqualTo("PERMANENTLY_CLOSED");
        assertThat(closed.get(0).get("recordStatus").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void doesNotSearchShareOrReviewContent() throws Exception {
        assertThat(ids("Phượng")).isEmpty();
        assertThat(ids("yên tĩnh")).isEmpty();
        assertThat(ids("ngon")).isEmpty();
    }

    @Test
    void resultCarriesBranchAddressPinAndCategoryNames() throws Exception {
        var place = search("q", "highlands lê lợi").get("content").get(0);
        assertThat(place.get("id").asText()).isEqualTo("hl-loi");
        assertThat(place.get("name").asText()).isEqualTo("Highlands Coffee");
        assertThat(place.at("/location/address").asText()).isEqualTo("86 Lê Lợi, Quận 1, TP.HCM");
        assertThat(place.at("/location/latitude").asDouble()).isEqualTo(10.77);
        assertThat(place.get("primaryCategoryId").asText()).isEqualTo("cafe");
        assertThat(place.at("/primaryCategory/id").asText()).isEqualTo("cafe");
        assertThat(place.at("/primaryCategory/name").asText()).isEqualTo("Café");
        assertThat(mapper.convertValue(place.get("secondaryCategoryIds"), List.class)).containsExactly("bakery", "study");
        assertThat(place.at("/secondaryCategories/0/id").asText()).isEqualTo("bakery");
        assertThat(place.at("/secondaryCategories/0/name").asText()).isEqualTo("Bánh mì");
        assertThat(place.at("/secondaryCategories/1/name").asText()).isEqualTo("Học tập");

        var noPin = search("q", "không địa chỉ").get("content").get(0);
        assertThat(noPin.at("/location/address").isNull()).isTrue();
        assertThat(noPin.at("/primaryCategory/name").asText()).isEqualTo("Restaurant/Food");
        assertThat(noPin.get("secondaryCategories")).isEmpty();
    }

    @Test
    void ranksNameMatchesBeforeAddressMatchesDeterministically() throws Exception {
        jdbc.update("""
                insert into places(id, name, primary_category_id, address) values
                    ('exact', 'Đà Lạt', 'cafe', 'Lâm Đồng'),
                    ('prefix', 'Đà Lạt Bakery', 'cafe', 'TP.HCM'),
                    ('contains', 'Sữa Chua Đà Lạt', 'cafe', 'Hà Nội')
                """);
        assertThat(ids("da lat")).containsExactly("exact", "prefix", "contains", "closed", "muoi");
        assertThat(ids("da lat")).isEqualTo(ids("ĐÀ LẠT"));
    }

    @Test
    void filtersByCategoryAndPaginatesKeywordResults() throws Exception {
        var page = search("q", "đà lạt", "page", "0", "size", "1");
        assertThat(page.get("totalElements").asLong()).isEqualTo(2);
        assertThat(page.get("totalPages").asInt()).isEqualTo(2);
        assertThat(page.at("/content/0/id").asText()).isEqualTo("closed");
        var second = search("q", "đà lạt", "page", "1", "size", "1");
        assertThat(second.at("/content/0/id").asText()).isEqualTo("muoi");
        assertThat(second.get("last").asBoolean()).isTrue();

        var byCategory = search("q", "highlands", "categoryId", "study").get("content");
        assertThat(byCategory).hasSize(1);
        assertThat(byCategory.get(0).get("id").asText()).isEqualTo("hl-loi");
    }

    @Test
    void blankQueryListsAllVisiblePlacesAndInvalidQueriesAreRejected() throws Exception {
        assertThat(search("q", "   ").get("totalElements").asLong()).isEqualTo(6);
        assertThat(ids("không-có-quán-này")).isEmpty();
        mvc.perform(get("/api/places").param("q", "a b c d e f g h i j k"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
        mvc.perform(get("/api/places").param("q", "x".repeat(201))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/places").param("q", "a b c d e f g h i j")).andExpect(status().isOk());
    }

    @Test
    void placeDetailCarriesCategoryNamesToo() throws Exception {
        mvc.perform(get("/api/places/hl-loi")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.primaryCategory.name").value("Café"))
                .andExpect(jsonPath("$.data.secondaryCategories[1].id").value("study"))
                .andExpect(jsonPath("$.data.rating").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.reviewCount").value(0));
    }

    @Test
    void filtersByMinRatingUsingLiveReviewScoringAndCommunityWeights() throws Exception {
        Instant t1 = Instant.parse("2026-11-20T10:00:00Z");
        Instant t2 = Instant.parse("2026-11-21T10:00:00Z");
        // hl-loi: alice's older score=2 is superseded by newer score=5 with 1 community rating of 3 => P=4.0, w=2.0 -> 4.0
        jdbc.update("""
                insert into posts(id, author_id, content, privacy, post_type, place_id, publish_status, published_at, edit_count, version)
                values ('rev-loi-old', 'alice', 'Cũ', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-20T10:00:00Z', null, 1),
                       ('rev-loi-new', 'alice', 'Mới', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-21T10:00:00Z', null, 1),
                       ('rev-hue-a', 'alice', 'Tốt', 'PUBLIC', 'REVIEW', 'hl-hue', 'PUBLISHED', '2026-11-20T10:00:00Z', null, 1),
                       ('rev-hue-b', 'bob', 'Ổn', 'PUBLIC', 'REVIEW', 'hl-hue', 'PUBLISHED', '2026-11-21T10:00:00Z', null, 1),
                       ('rev-closed', 'carol', 'Từng ngon', 'PUBLIC', 'REVIEW', 'closed', 'PUBLISHED', '2026-11-21T10:00:00Z', null, 1),
                       ('share-unrated', 'alice', 'Quán 5 sao xuất sắc', 'PUBLIC', 'SHARE', 'no-address', 'PUBLISHED', '2026-11-21T10:00:00Z', 0, 1),
                       ('rev-deleted', 'bob', 'Đã xóa', 'PUBLIC', 'REVIEW', 'no-address', 'DELETED', null, null, 1)
                """);
        jdbc.update("""
                insert into review_data(post_id, author_score)
                values ('rev-loi-old', 2), ('rev-loi-new', 5), ('rev-hue-a', 5), ('rev-hue-b', 4), ('rev-closed', 3), ('rev-deleted', 5)
                """);
        jdbc.update("""
                insert into community_ratings(review_post_id, rater_id, score)
                values ('rev-loi-new', 'rater-1', 3),
                       ('rev-hue-b', 'rater-1', 4), ('rev-hue-b', 'rater-2', 4), ('rev-hue-b', 'rater-3', 4)
                """);
        // muoi has no REVIEW post history -> falls back to place_rating_summary; merged is non-ACTIVE -> excluded;
        // no-address has a DELETED REVIEW in posts -> stale summary row must be ignored.
        jdbc.update("""
                insert into place_rating_summary(place_id, rating, review_count)
                values ('muoi', 4.6000, 5), ('merged', 5.0000, 9), ('no-address', 5.0000, 1)
                """);

        var expectedHue = ReviewScoring.placeScore(List.of(
                new ReviewScoring.ReviewInput("rev-hue-a", "alice", t1, "PUBLISHED", 5, 0, null),
                new ReviewScoring.ReviewInput("rev-hue-b", "bob", t2, "PUBLISHED", 4, 3, 4.0)
        ));
        assertThat(expectedHue.rating()).isEqualTo(4.25);

        var min4 = search("minRating", "4");
        assertThat(min4.get("totalElements").asLong()).isEqualTo(3);
        var items = min4.get("content");
        assertThat(items.get(0).get("id").asText()).isEqualTo("muoi");
        assertThat(items.get(0).get("rating").asDouble()).isEqualTo(4.6);
        assertThat(items.get(0).get("reviewCount").asInt()).isEqualTo(5);
        assertThat(items.get(1).get("id").asText()).isEqualTo("hl-hue");
        assertThat(items.get(1).get("rating").asDouble()).isEqualTo(expectedHue.rating());
        assertThat(items.get(1).get("reviewCount").asInt()).isEqualTo(expectedHue.reviewCount());
        assertThat(items.get(2).get("id").asText()).isEqualTo("hl-loi");
        assertThat(items.get(2).get("rating").asDouble()).isEqualTo(4.0);
        assertThat(items.get(2).get("reviewCount").asInt()).isEqualTo(1);

        // Permanently closed ACTIVE place with score 3 is discoverable at minRating=1; unrated/merged are excluded.
        var min1Ids = new ArrayList<String>();
        search("minRating", "1").get("content").forEach(node -> min1Ids.add(node.get("id").asText()));
        assertThat(min1Ids).containsExactly("muoi", "hl-hue", "hl-loi", "closed");

        // Combined q + categoryId + minRating
        var combined = search("q", "highlands", "categoryId", "study", "minRating", "4");
        assertThat(combined.get("totalElements").asLong()).isEqualTo(1);
        assertThat(combined.at("/content/0/id").asText()).isEqualTo("hl-loi");

        // Empty result above max rating and zero SHARE content match
        var empty = search("categoryId", "cafe", "minRating", "4.8");
        assertThat(empty.get("content")).isEmpty();
        assertThat(empty.get("totalElements").asLong()).isZero();
        assertThat(ids("5 sao")).isEmpty();

        // Unrated place preserves rating: null, reviewCount: 0
        mvc.perform(get("/api/places/no-address")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rating").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.reviewCount").value(0));
    }

    @Test
    void rejectsInvalidMinRatingDuplicatesAndDeferredFilters() throws Exception {
        for (String bad : new String[]{"", " ", "abc", "NaN", "Infinity", "-Infinity", "0", "0.99", "5.01"}) {
            mvc.perform(get("/api/places").param("minRating", bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }
        for (String ok : new String[]{"1", "1.0", "5", "5.0"}) {
            mvc.perform(get("/api/places").param("minRating", ok)).andExpect(status().isOk());
        }
        mvc.perform(get("/api/places").param("minRating", "3").param("minRating", "4"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/places").param("attributeIds", "quiet-space"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/places").param("amenityIds", "wifi"))
                .andExpect(status().isOk());

        jdbc.update("""
                insert into posts(id, author_id, content, privacy, post_type, place_id, publish_status, published_at, edit_count, version)
                values ('rev-patch', 'alice', 'Đáng thử', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-21T10:00:00Z', null, 1)
                """);
        jdbc.update("insert into review_data(post_id, author_score) values ('rev-patch', 4)");
        jdbc.update("insert into community_ratings(review_post_id, rater_id, score) values ('rev-patch', 'bob', 5)");
        try {
            CurrentUserContext.setForTests("operator", List.of("ADMIN"));
            mvc.perform(patch("/api/places/hl-loi")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Highlands Coffee Flagship\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.name").value("Highlands Coffee Flagship"))
                    .andExpect(jsonPath("$.data.rating").value(4.5))
                    .andExpect(jsonPath("$.data.reviewCount").value(1));
        } finally {
            CurrentUserContext.clearForTests();
        }
    }

    @Test
    void repositoryValidatesAttributeIdsDeduplicatesAndGuardsEmptyAllowedPlaceIds() {
        PlaceReadRepository repo = new PlaceReadRepository(jdbc, schema);

        assertThat(repo.findExistingAttributeIds(null)).isEmpty();
        assertThat(repo.findExistingAttributeIds(List.of())).isEmpty();
        assertThat(repo.findExistingAttributeIds(List.of("drink-quality", "quiet-space", "unknown-attr")))
                .containsExactlyInAnyOrder("drink-quality", "quiet-space");

        var emptyAllowed = repo.searchVisible(List.of(), null, null, List.of(), List.of(), PageRequest.of(0, 10));
        assertThat(emptyAllowed.getTotalElements()).isZero();
        assertThat(emptyAllowed.getContent()).isEmpty();

        jdbc.update("""
                insert into place_attribute_summary(place_id, attribute_id, respondents, average_score, positive_count, negative_count)
                values ('muoi', 'drink-quality', 3, 4.67, 2, 0),
                       ('closed', 'drink-quality', 2, null, 2, 0),
                       ('merged', 'drink-quality', 4, 4.75, 4, 0)
                """);

        var matched = repo.searchVisible(
                List.of(),
                null,
                null,
                List.of("drink-quality", "drink-quality"),
                List.of("muoi", "closed", "merged"),
                PageRequest.of(0, 10));
        assertThat(matched.getContent().stream().map(PlaceResponse::id)).containsExactly("muoi");
    }
}
