package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAmenitiesClient;
import com.socialapp.post.controller.AreaController;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.repository.PlaceReadRepository;
import feign.FeignException;
import feign.Request;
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
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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
        var placeQueryService = new PlaceQueryService(new PlaceReadRepository(jdbc, schema), fanpageAmenities);
        mvc = MockMvcBuilders.standaloneSetup(
                        new PlaceController(placeQueryService, mapper),
                        new AreaController(placeQueryService))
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
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as("GET /api/places body=%s", response.getContentAsString()).isEqualTo(200);
        return mapper.readTree(response.getContentAsByteArray()).get("data");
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
    void rejectsInvalidParamsDuplicatesAndOutOfScopeFilters() throws Exception {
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

        for (String badAttr : new String[]{"", " ", "drink-quality,", ",drink-quality", "drink-quality,,quiet-space", "unknown-attr", "study"}) {
            mvc.perform(get("/api/places").param("attributeIds", badAttr))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        Request dummyReq = Request.create(
                Request.HttpMethod.GET, "/internal/fanpages/places-by-amenities", Collections.emptyMap(), null, null, null);
        when(fanpageAmenities.getPlacesByAmenities(List.of("unknown-amenity")))
                .thenThrow(new BadRequestException("Unsupported amenity ID"));
        when(fanpageAmenities.getPlacesByAmenities(List.of("unknown-feign")))
                .thenThrow(new FeignException.BadRequest("400", dummyReq, null, null));

        for (String badAmenity : new String[]{"", " ", "wifi,", ",wifi", "wifi,,parking", "unknown-amenity", "unknown-feign"}) {
            mvc.perform(get("/api/places").param("amenityIds", badAmenity))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        String twentyOneAttrs = IntStream.rangeClosed(1, 21).mapToObj(i -> "attr-" + i).collect(Collectors.joining(","));
        String twentyOneAmenities = IntStream.rangeClosed(1, 21).mapToObj(i -> "amenity-" + i).collect(Collectors.joining(","));
        mvc.perform(get("/api/places").param("attributeIds", twentyOneAttrs))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
        mvc.perform(get("/api/places").param("amenityIds", twentyOneAmenities))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        for (String outOfScope : new String[]{"minPrice", "maxPrice", "area", "district", "radius"}) {
            mvc.perform(get("/api/places").param(outOfScope, "1"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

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
    void filtersByAttributeIdsUsingLiveAdvantageThresholdSummaryFallbackAndExclusions() throws Exception {
        // Live reviews on hl-loi: drink-quality = [5,4,5] (100% -> Advantage),
        // quiet-space = [5,4,2,3] (50% tie -> NOT Advantage), service-quality = [1,2,5] (33% -> Disadvantage).
        jdbc.update("""
                insert into posts(id, author_id, content, privacy, post_type, place_id, publish_status, published_at, edit_count, version)
                values ('loi-r1', 'u1', 'ok', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-10T10:00:00Z', null, 1),
                       ('loi-r2', 'u2', 'ok', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-11T10:00:00Z', null, 1),
                       ('loi-r3', 'u3', 'ok', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-12T10:00:00Z', null, 1),
                       ('loi-r4', 'u4', 'ok', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-13T10:00:00Z', null, 1),
                       ('loi-pref-old', 'pref-author', 'old', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-18T10:00:00Z', null, 1),
                       ('loi-pref-new', 'pref-author', 'new', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-19T10:00:00Z', null, 1),
                       ('hue-r1', 'u1', 'drink-quality quiet-space', 'PUBLIC', 'REVIEW', 'hl-hue', 'PUBLISHED', '2026-11-10T10:00:00Z', null, 1),
                       ('hue-r2', 'friend-author', 'secret quiet-space', 'FRIENDS', 'REVIEW', 'hl-hue', 'PUBLISHED', '2026-11-11T10:00:00Z', null, 1),
                       ('no-addr-del', 'u1', 'deleted', 'PUBLIC', 'REVIEW', 'no-address', 'DELETED', null, null, 1)
                """);
        jdbc.update("""
                insert into review_data(post_id, author_score)
                values ('loi-r1', 4), ('loi-r2', 4), ('loi-r3', 4), ('loi-r4', 3),
                       ('loi-pref-old', 5), ('loi-pref-new', 2),
                       ('hue-r1', 5), ('hue-r2', 5), ('no-addr-del', 5)
                """);
        jdbc.update("""
                insert into review_attribute_answers(review_post_id, attribute_id, score)
                values ('loi-r1', 'drink-quality', 5), ('loi-r2', 'drink-quality', 4), ('loi-r3', 'drink-quality', 5),
                       ('loi-r1', 'quiet-space', 5), ('loi-r2', 'quiet-space', 4), ('loi-r3', 'quiet-space', 2), ('loi-r4', 'quiet-space', 3),
                       ('loi-r1', 'service-quality', 1), ('loi-r2', 'service-quality', 2), ('loi-r3', 'service-quality', 5),
                       ('loi-pref-old', 'study-work-friendly', 5), ('loi-pref-new', 'study-work-friendly', 2),
                       ('hue-r1', 'drink-quality', 5), ('hue-r2', 'quiet-space', 5)
                """);
        // Summary fallback on reviewless muoi; closed has NULL average_score; no-address has a DELETED REVIEW; merged/archived non-ACTIVE.
        jdbc.update("""
                insert into place_attribute_summary(place_id, attribute_id, respondents, average_score, positive_count, negative_count)
                values ('muoi', 'drink-quality', 3, 4.67, 2, 0),
                       ('closed', 'food-quality', 2, null, 2, 0),
                       ('no-address', 'food-quality', 3, 4.5, 3, 0),
                       ('merged', 'drink-quality', 4, 5.0, 4, 0),
                       ('archived', 'drink-quality', 4, 5.0, 4, 0)
                """);

        var drinkIds = new ArrayList<String>();
        search("attributeIds", "drink-quality").get("content").forEach(node -> drinkIds.add(node.get("id").asText()));
        assertThat(drinkIds).containsExactly("muoi", "hl-hue", "hl-loi");

        var bothRepeated = new ArrayList<String>();
        JsonNode bothNode = mapper.readTree(
                mvc.perform(get("/api/places").param("attributeIds", "drink-quality", "quiet-space"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).get("data");
        bothNode.get("content").forEach(node -> bothRepeated.add(node.get("id").asText()));
        assertThat(bothRepeated).containsExactly("hl-hue");
        assertThat(bothNode.at("/content/0").has("authorId")).isFalse();
        assertThat(bothNode.at("/content/0").has("content")).isFalse();

        var bothComma = new ArrayList<String>();
        search("attributeIds", "drink-quality,quiet-space").get("content")
                .forEach(node -> bothComma.add(node.get("id").asText()));
        assertThat(bothComma).containsExactly("hl-hue");

        assertThat(search("attributeIds", "service-quality").get("totalElements").asLong()).isZero();
        assertThat(search("attributeIds", "food-quality").get("totalElements").asLong()).isZero();
        assertThat(search("attributeIds", "study-work-friendly").get("totalElements").asLong()).isZero();

        // Deleting newer review immediately restores author's older positive answer for study-work-friendly.
        jdbc.update("update posts set publish_status = 'DELETED', published_at = null where id = 'loi-pref-new'");
        var afterDelete = new ArrayList<String>();
        search("attributeIds", "study-work-friendly").get("content")
                .forEach(node -> afterDelete.add(node.get("id").asText()));
        assertThat(afterDelete).containsExactly("hl-loi");

        // posts.content containing 'yên tĩnh' never leaks into q search.
        assertThat(ids("yên tĩnh")).isEmpty();
    }

    @Test
    void filtersByAmenityIdsCombinedFiltersShortCircuitAndServiceUnavailable() throws Exception {
        jdbc.update("""
                insert into posts(id, author_id, content, privacy, post_type, place_id, publish_status, published_at, edit_count, version)
                values ('comb-hue', 'u1', 'ok', 'PUBLIC', 'REVIEW', 'hl-hue', 'PUBLISHED', '2026-11-20T10:00:00Z', null, 1),
                       ('comb-loi', 'u2', 'ok', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-20T10:00:00Z', null, 1)
                """);
        jdbc.update("insert into review_data(post_id, author_score) values ('comb-hue', 5), ('comb-loi', 4)");
        jdbc.update("""
                insert into review_attribute_answers(review_post_id, attribute_id, score)
                values ('comb-hue', 'drink-quality', 5), ('comb-loi', 'drink-quality', 5)
                """);

        when(fanpageAmenities.getPlacesByAmenities(List.of("wifi")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(
                        List.of("wifi"), List.of("hl-loi", "hl-hue", "merged", "archived")));
        when(fanpageAmenities.getPlacesByAmenities(List.of("wifi", "parking")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(
                        List.of("wifi", "parking"), List.of("hl-hue")));
        when(fanpageAmenities.getPlacesByAmenities(List.of("outdoor-seating")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(
                        List.of("outdoor-seating"), List.of()));
        when(fanpageAmenities.getPlacesByAmenities(List.of("delivery")))
                .thenThrow(new ServiceUnavailableException("Amenity filter service is temporarily unavailable"));

        var wifiIds = new ArrayList<String>();
        search("amenityIds", "wifi").get("content").forEach(node -> wifiIds.add(node.get("id").asText()));
        assertThat(wifiIds).containsExactly("hl-hue", "hl-loi");

        JsonNode normalizedMulti = mapper.readTree(
                mvc.perform(get("/api/places").param("amenityIds", "WiFi,PARKING", "wifi"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsByteArray()).get("data");
        verify(fanpageAmenities).getPlacesByAmenities(List.of("wifi", "parking"));
        assertThat(normalizedMulti.get("totalElements").asLong()).isEqualTo(1);
        assertThat(normalizedMulti.at("/content/0/id").asText()).isEqualTo("hl-hue");

        var emptyShortCircuit = search("amenityIds", "outdoor-seating");
        assertThat(emptyShortCircuit.get("totalElements").asLong()).isZero();
        assertThat(emptyShortCircuit.get("content")).isEmpty();

        mvc.perform(get("/api/places").param("amenityIds", "delivery"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false));
        mvc.perform(get("/api/places").param("categoryId", "cafe"))
                .andExpect(status().isOk());

        var page0 = search(
                "q", "highlands", "categoryId", "cafe", "minRating", "4",
                "attributeIds", "drink-quality", "amenityIds", "wifi", "page", "0", "size", "1");
        assertThat(page0.get("totalElements").asLong()).isEqualTo(2);
        assertThat(page0.get("totalPages").asInt()).isEqualTo(2);
        assertThat(page0.get("last").asBoolean()).isFalse();
        assertThat(page0.at("/content/0/id").asText()).isEqualTo("hl-hue");

        var page1 = search(
                "q", "highlands", "categoryId", "cafe", "minRating", "4",
                "attributeIds", "drink-quality", "amenityIds", "wifi", "page", "1", "size", "1");
        assertThat(page1.get("last").asBoolean()).isTrue();
        assertThat(page1.at("/content/0/id").asText()).isEqualTo("hl-loi");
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

    @Test
    void listsCanonicalAreasAndFiltersByPriceLevelsAndAreaIds() throws Exception {
        mvc.perform(get("/api/areas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(13))
                .andExpect(jsonPath("$.data[0].id").value("hcm-quan-1"))
                .andExpect(jsonPath("$.data[12].id").value("dn-hai-chau"));

        jdbc.update("update places set price_level = 'MODERATE', area_id = 'hcm-quan-1' where id = 'hl-loi'");
        jdbc.update("update places set price_level = 'UPSCALE', area_id = 'hcm-quan-1' where id = 'hl-hue'");
        jdbc.update("update places set price_level = 'BUDGET', area_id = 'dl-da-lat' where id = 'muoi'");
        jdbc.update("update places set price_level = 'BUDGET', area_id = 'dl-da-lat' where id = 'closed'");
        jdbc.update("update places set price_level = 'BUDGET', area_id = 'hcm-quan-1' where id = 'merged'");
        jdbc.update("update places set price_level = 'BUDGET', area_id = 'dl-da-lat' where id = 'archived'");

        var byPriceIds = new ArrayList<String>();
        search("priceLevels", "budget,MODERATE").get("content").forEach(n -> byPriceIds.add(n.get("id").asText()));
        assertThat(byPriceIds).containsExactlyInAnyOrder("hl-loi", "muoi", "closed");

        var byAreaIds = new ArrayList<String>();
        JsonNode areaNode = mapper.readTree(mvc.perform(get("/api/places")
                        .param("areaIds", "HCM-Quan-1", "dl-da-lat"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).get("data");
        areaNode.get("content").forEach(n -> byAreaIds.add(n.get("id").asText()));
        assertThat(byAreaIds).containsExactlyInAnyOrder("hl-loi", "hl-hue", "muoi", "closed");

        jdbc.update("""
                insert into posts(id, author_id, content, privacy, post_type, place_id, publish_status, published_at, edit_count, version)
                values ('comb-price-hue', 'u1', '500k Bình dân', 'PUBLIC', 'REVIEW', 'hl-hue', 'PUBLISHED', '2026-11-20T10:00:00Z', null, 1),
                       ('comb-price-loi', 'u2', 'ok', 'PUBLIC', 'REVIEW', 'hl-loi', 'PUBLISHED', '2026-11-20T10:00:00Z', null, 1)
                """);
        jdbc.update("insert into review_data(post_id, author_score) values ('comb-price-hue', 5), ('comb-price-loi', 4)");
        jdbc.update("""
                insert into review_attribute_answers(review_post_id, attribute_id, score)
                values ('comb-price-hue', 'drink-quality', 5), ('comb-price-loi', 'drink-quality', 5)
                """);
        when(fanpageAmenities.getPlacesByAmenities(List.of("wifi")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(
                        List.of("wifi"), List.of("hl-loi", "hl-hue")));

        var page0 = search(
                "q", "highlands", "categoryId", "cafe", "minRating", "4",
                "attributeIds", "drink-quality", "amenityIds", "wifi",
                "priceLevels", "MODERATE,UPSCALE", "areaIds", "hcm-quan-1",
                "page", "0", "size", "1");
        assertThat(page0.get("totalElements").asLong()).isEqualTo(2);
        assertThat(page0.get("totalPages").asInt()).isEqualTo(2);
        assertThat(page0.get("last").asBoolean()).isFalse();
        assertThat(page0.at("/content/0").has("authorId")).isFalse();
        assertThat(page0.at("/content/0").has("content")).isFalse();

        var page1 = search(
                "q", "highlands", "categoryId", "cafe", "minRating", "4",
                "attributeIds", "drink-quality", "amenityIds", "wifi",
                "priceLevels", "MODERATE,UPSCALE", "areaIds", "hcm-quan-1",
                "page", "1", "size", "1");
        assertThat(page1.get("last").asBoolean()).isTrue();

        assertThat(ids("500k")).isEmpty();
        assertThat(ids("Bình dân")).isEmpty();

        String twentyOnePrices = String.join(",", Collections.nCopies(21, "BUDGET"));
        String twentyOneAreas = IntStream.rangeClosed(1, 21).mapToObj(i -> "area-" + i).collect(Collectors.joining(","));
        for (String badPrice : new String[]{"", "BUDGET,", "CHEAP", twentyOnePrices}) {
            mvc.perform(get("/api/places").param("priceLevels", badPrice))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }
        for (String badArea : new String[]{"", "unknown-area", twentyOneAreas}) {
            mvc.perform(get("/api/places").param("areaIds", badArea))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }
        for (String outOfScope : new String[]{"minPrice", "maxPrice", "priceRange", "priceLevel", "area", "district", "radius"}) {
            mvc.perform(get("/api/places").param(outOfScope, "1"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        try {
            CurrentUserContext.setForTests("operator", List.of("ADMIN"));
            mvc.perform(patch("/api/places/no-address")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"priceLevel\":\"LUXURY\",\"areaId\":\"hn-hai-ba-trung\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.priceLevel").value("LUXURY"))
                    .andExpect(jsonPath("$.data.area.id").value("hn-hai-ba-trung"));
            for (String badPatch : new String[]{
                    "{\"priceLevel\":\"FREE\"}",
                    "{\"areaId\":\"unknown-area\"}",
                    "{\"name\":null}"
            }) {
                mvc.perform(patch("/api/places/no-address")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(badPatch))
                        .andExpect(status().isBadRequest());
            }
            mvc.perform(patch("/api/places/no-address")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"priceLevel\":null}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.priceLevel").doesNotExist())
                    .andExpect(jsonPath("$.data.area.id").value("hn-hai-ba-trung"));
            mvc.perform(patch("/api/places/no-address")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"areaId\":null}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.priceLevel").doesNotExist())
                    .andExpect(jsonPath("$.data.area").doesNotExist());
        } finally {
            CurrentUserContext.clearForTests();
        }
    }
}
