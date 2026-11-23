package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.repository.PlaceReadRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tìm Place theo TÊN hoặc ĐỊA CHỈ trên PostgreSQL thật (FR-07, AT-38). */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PlaceSearchPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String schema;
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
        mvc = MockMvcBuilders.standaloneSetup(new PlaceController(
                        new PlaceQueryService(new PlaceReadRepository(jdbc, schema)), mapper))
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
                .andExpect(jsonPath("$.data.secondaryCategories[1].id").value("study"));
    }
}
