package com.socialapp.post.service;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.post.dto.AreaResponse;
import com.socialapp.post.dto.PlacePatchRequest;
import com.socialapp.post.dto.OutingVenueFacts;
import com.socialapp.post.repository.PlaceRecommendationInputRepository;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.repository.PlaceReadRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class PlaceReadRepositoryPriceAreaPostgresTest {
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private String schema;
    private PlaceReadRepository repository;

    @BeforeEach
    void setup() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "place_price_area_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("create schema " + schema);
        Flyway.configure().dataSource(url, user, password).defaultSchema(schema).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
        repository = new PlaceReadRepository(jdbc, schema);
        seed();
    }

    @AfterEach
    void cleanup() {
        admin.execute("drop schema if exists " + schema + " cascade");
    }

    private void seed() {
        jdbc.update("""
                insert into places(id, name, primary_category_id, price_level, area_id, business_status, record_status)
                values ('p-priced', 'Priced Q1', 'cafe', 'MODERATE', 'hcm-quan-1', 'ACTIVE', 'ACTIVE'),
                       ('p-budget-dalat', 'Budget Da Lat', 'cafe', 'BUDGET', 'dl-da-lat', 'ACTIVE', 'ACTIVE'),
                       ('p-upscale-q1', 'Upscale Q1', 'restaurant-food', 'UPSCALE', 'hcm-quan-1', 'ACTIVE', 'ACTIVE'),
                       ('p-legacy', 'Legacy Unpriced', 'cafe', null, null, 'ACTIVE', 'ACTIVE'),
                       ('p-merged', 'Merged Priced', 'cafe', 'BUDGET', 'hcm-quan-1', 'ACTIVE', 'MERGED'),
                       ('p-archived', 'Archived Priced', 'cafe', 'MODERATE', 'dl-da-lat', 'ACTIVE', 'ARCHIVED')
                """);
    }

    @Test
    void verifiedGroupVisitFactsReachRankingAndCanBeRevoked() {
        var inputs = new PlaceRecommendationInputRepository(jdbc, schema);
        String id = "p-priced";
        repository.replaceOutingFacts(id, new OutingVenueFacts(30, true, 70000));
        var place = inputs.page("", 20).places().stream().filter(p -> p.placeId().equals(id)).findFirst().orElseThrow();
        assertThat(place.capacity()).isEqualTo(30);
        assertThat(place.areaName()).isEqualTo("Quận 1");
        assertThat(place.wheelchairAccessible()).isTrue();
        assertThat(place.maxSpendPerPerson()).isEqualTo(70000);
        assertThat(repository.findVisibleById(id).orElseThrow().outingFacts())
                .isEqualTo(new OutingVenueFacts(30, true, 70000));

        repository.replaceOutingFacts(id, new OutingVenueFacts(null, null, null));
        var revoked = inputs.page("", 20).places().stream().filter(p -> p.placeId().equals(id)).findFirst().orElseThrow();
        assertThat(revoked.capacity()).isNull();
        assertThat(revoked.wheelchairAccessible()).isNull();
        assertThat(revoked.maxSpendPerPerson()).isNull();
        assertThat(repository.findVisibleById(id).orElseThrow().outingFacts())
                .isEqualTo(new OutingVenueFacts(null, null, null));
    }

    @Test
    void listsAreasChecksExistingIdsAndProjectsPriceAndArea() {
        List<AreaResponse> areas = repository.findAllAreas();
        assertThat(areas).hasSize(13);
        assertThat(areas.get(0)).isEqualTo(new AreaResponse("hcm-quan-1", "Quận 1", "TP.HCM"));
        assertThat(areas.get(12)).isEqualTo(new AreaResponse("dn-hai-chau", "Hải Châu", "Đà Nẵng"));

        assertThat(repository.findExistingAreaIds(null)).isEmpty();
        assertThat(repository.findExistingAreaIds(List.of())).isEmpty();
        assertThat(repository.findExistingAreaIds(List.of("hcm-quan-1", "missing")))
                .containsExactly("hcm-quan-1");

        PlaceResponse priced = repository.findVisibleById("p-priced").orElseThrow();
        assertThat(priced.priceLevel()).isEqualTo("MODERATE");
        assertThat(priced.area()).isEqualTo(new PlaceResponse.Area("hcm-quan-1", "Quận 1", "TP.HCM"));

        PlaceResponse legacy = repository.findVisibleById("p-legacy").orElseThrow();
        assertThat(legacy.priceLevel()).isNull();
        assertThat(legacy.area()).isNull();
    }

    @Test
    void filtersByPriceLevelsAndAreaIdsWithOrWithinAndAcrossAndKeepsLegacyWhenUnfiltered() {
        var unfiltered = repository.searchVisible(
                List.of(), null, null, List.of(), null, List.of(), List.of(), PageRequest.of(0, 10));
        assertThat(unfiltered.getContent().stream().map(PlaceResponse::id))
                .containsExactlyInAnyOrder("p-priced", "p-budget-dalat", "p-upscale-q1", "p-legacy");

        var byPrice = repository.searchVisible(
                List.of(), null, null, List.of(), null, List.of("BUDGET", "MODERATE"), List.of(), PageRequest.of(0, 10));
        assertThat(byPrice.getContent().stream().map(PlaceResponse::id))
                .containsExactlyInAnyOrder("p-priced", "p-budget-dalat");

        var byArea = repository.searchVisible(
                List.of(), null, null, List.of(), null, List.of(), List.of("hcm-quan-1", "dl-da-lat"), PageRequest.of(0, 10));
        assertThat(byArea.getContent().stream().map(PlaceResponse::id))
                .containsExactlyInAnyOrder("p-priced", "p-budget-dalat", "p-upscale-q1");

        var combined = repository.searchVisible(
                List.of(), null, null, List.of(), null, List.of("MODERATE", "UPSCALE"), List.of("hcm-quan-1"), PageRequest.of(0, 10));
        assertThat(combined.getContent().stream().map(PlaceResponse::id))
                .containsExactlyInAnyOrder("p-priced", "p-upscale-q1");
    }

    @Test
    void updatesPriceLevelAndAreaAndRejectsUnknownAreaId() {
        PlaceResponse updated = repository.update(
                "p-legacy",
                new PlacePatchRequest(null, null, null, null, null, "UPSCALE", "hn-hoan-kiem"));
        assertThat(updated.priceLevel()).isEqualTo("UPSCALE");
        assertThat(updated.area()).isEqualTo(new PlaceResponse.Area("hn-hoan-kiem", "Hoàn Kiếm", "Hà Nội"));

        PlaceResponse cleared = repository.update(
                "p-priced",
                new PlacePatchRequest(null, null, null, null, null, null, null, true, true));
        assertThat(cleared.priceLevel()).isNull();
        assertThat(cleared.area()).isNull();

        assertThatThrownBy(() -> repository.update(
                "p-legacy",
                new PlacePatchRequest(null, null, null, null, null, null, "unknown-area")))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Unknown area ID");
    }
}
