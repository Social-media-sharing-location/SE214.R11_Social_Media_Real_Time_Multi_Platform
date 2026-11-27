package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.post.controller.PlaceController;
import com.socialapp.post.dto.PlaceAttributesResponse;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.PlaceReadRepository.AttributeSummaryRow;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Unit and controller tests for SE214-33 (#78): >50% Advantage/Disadvantage classification,
 * exact 50% and neutral hiding, deterministic sorting, default 5/2 truncation with hasMore,
 * OpenAPI {@code oneOf} JSON serialization, and query parameter validation.
 */
class PlaceAttributesAggregationTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void exactFiftyPercentAndNeutralAreHiddenInBothCollapsedAndExpandedViews() {
        List<AttributeSummaryRow> rows = List.of(
                new AttributeSummaryRow("exact-50-pos", "50% tích cực", 4, new BigDecimal("3.5000"), 2, 1),
                new AttributeSummaryRow("exact-50-neg", "50% tiêu cực", 4, new BigDecimal("2.5000"), 1, 2),
                new AttributeSummaryRow("all-neutral", "Toàn điểm 3", 3, new BigDecimal("3.0000"), 0, 0),
                new AttributeSummaryRow("single-neutral", "Một điểm 3", 1, new BigDecimal("3.0000"), 0, 0),
                new AttributeSummaryRow("single-pos", "Một điểm 4", 1, new BigDecimal("4.0000"), 1, 0),
                new AttributeSummaryRow("single-neg", "Một điểm 2", 1, new BigDecimal("2.0000"), 0, 1)
        );

        for (boolean expanded : new boolean[]{false, true}) {
            PlaceAttributesResponse res = PlaceReadRepository.classifyAttributes("place-1", rows, expanded);
            assertThat(res.placeId()).isEqualTo("place-1");
            assertThat(res.advantages()).extracting(PlaceAttributesResponse.AttributeResult::attributeId)
                    .containsExactly("single-pos");
            assertThat(res.advantages().get(0).positiveRatio()).isEqualTo(1.0);
            assertThat(res.advantages().get(0).negativeRatio()).isNull();

            assertThat(res.disadvantages()).extracting(PlaceAttributesResponse.AttributeResult::attributeId)
                    .containsExactly("single-neg");
            assertThat(res.disadvantages().get(0).negativeRatio()).isEqualTo(1.0);
            assertThat(res.disadvantages().get(0).positiveRatio()).isNull();
            assertThat(res.hasMore()).isFalse();
        }
    }

    @Test
    void sortsProsAndConsByCountThenExactRatioThenScoreThenIdAndTruncatesToFiveProsTwoCons() throws Exception {
        List<AttributeSummaryRow> rows = List.of(
                // 7 Advantages:
                new AttributeSummaryRow("pro-1", "Ưu 1", 6, new BigDecimal("4.5000"), 5, 1),
                // Same count=4, same ratio 4/5=0.8: pro-high (avg 4.6) before pro-b/pro-a (avg 4.2, id ASC)
                new AttributeSummaryRow("pro-b", "Ưu B", 5, new BigDecimal("4.2000"), 4, 0),
                new AttributeSummaryRow("pro-a", "Ưu A", 5, new BigDecimal("4.2000"), 4, 0),
                new AttributeSummaryRow("pro-high", "Ưu Cao", 5, new BigDecimal("4.6000"), 4, 0),
                // count=4, ratio 4/7 (0.5714) -> after 4/5
                new AttributeSummaryRow("pro-5", "Ưu 5", 7, new BigDecimal("3.7143"), 4, 2),
                // count=3, ratio 3/3 (1.0) -> cut off when expanded=false
                new AttributeSummaryRow("pro-6", "Ưu 6", 3, new BigDecimal("4.6667"), 3, 0),
                new AttributeSummaryRow("pro-7", "Ưu 7", 4, new BigDecimal("4.0000"), 3, 1),

                // 3 Disadvantages:
                new AttributeSummaryRow("con-1", "Nhược 1", 5, new BigDecimal("1.8000"), 0, 4),
                // Same count=3, same ratio 3/4=0.75: lower avg score (1.50) ranks stronger con than (2.25)
                new AttributeSummaryRow("con-mild", "Nhược Nhẹ", 4, new BigDecimal("2.2500"), 1, 3),
                new AttributeSummaryRow("con-severe", "Nhược Nặng", 4, new BigDecimal("1.5000"), 1, 3),

                // 2 Unclassified (must stay hidden even when expanded=true):
                new AttributeSummaryRow("unclass-1", "Chưa rõ 1", 4, new BigDecimal("3.5000"), 2, 1),
                new AttributeSummaryRow("unclass-2", "Chưa rõ 2", 2, new BigDecimal("3.0000"), 1, 1)
        );

        PlaceAttributesResponse collapsed = PlaceReadRepository.classifyAttributes("place-25", rows, false);
        assertThat(collapsed.hasMore()).isTrue();
        assertThat(collapsed.advantages()).extracting(PlaceAttributesResponse.AttributeResult::attributeId)
                .containsExactly("pro-1", "pro-high", "pro-a", "pro-b", "pro-5");
        assertThat(collapsed.disadvantages()).extracting(PlaceAttributesResponse.AttributeResult::attributeId)
                .containsExactly("con-1", "con-severe");

        PlaceAttributesResponse expanded = PlaceReadRepository.classifyAttributes("place-25", rows, true);
        assertThat(expanded.hasMore()).isFalse();
        assertThat(expanded.advantages()).extracting(PlaceAttributesResponse.AttributeResult::attributeId)
                .containsExactly("pro-1", "pro-high", "pro-a", "pro-b", "pro-5", "pro-6", "pro-7");
        assertThat(expanded.disadvantages()).extracting(PlaceAttributesResponse.AttributeResult::attributeId)
                .containsExactly("con-1", "con-severe", "con-mild");

        JsonNode json = mapper.readTree(mapper.writeValueAsString(collapsed));
        assertThat(json.path("placeId").asText()).isEqualTo("place-25");
        assertThat(json.path("hasMore").asBoolean()).isTrue();
        for (JsonNode adv : json.path("advantages")) {
            assertThat(adv.has("positiveRatio")).isTrue();
            assertThat(adv.has("negativeRatio")).isFalse();
        }
        for (JsonNode dis : json.path("disadvantages")) {
            assertThat(dis.has("negativeRatio")).isTrue();
            assertThat(dis.has("positiveRatio")).isFalse();
        }
    }

    @Test
    void hasMoreIsFalseWhenWithinDefaultLimitsEvenIfUnclassifiedAttributesExist() {
        List<AttributeSummaryRow> rows = List.of(
                new AttributeSummaryRow("drink-quality", "Chất lượng đồ uống", 5, new BigDecimal("3.8000"), 3, 1),
                new AttributeSummaryRow("quiet-space", "Không gian yên tĩnh", 4, new BigDecimal("2.2500"), 1, 3),
                new AttributeSummaryRow("service-quality", "Chất lượng phục vụ", 4, new BigDecimal("3.5000"), 2, 1)
        );

        PlaceAttributesResponse collapsed = PlaceReadRepository.classifyAttributes("place-1", rows, false);
        assertThat(collapsed.hasMore()).isFalse();
        assertThat(collapsed.advantages()).hasSize(1);
        assertThat(collapsed.advantages().get(0).averageScore()).isEqualTo(3.8);
        assertThat(collapsed.advantages().get(0).positiveRatio()).isEqualTo(0.6);
        assertThat(collapsed.disadvantages()).hasSize(1);
        assertThat(collapsed.disadvantages().get(0).averageScore()).isEqualTo(2.25);
        assertThat(collapsed.disadvantages().get(0).negativeRatio()).isEqualTo(0.75);
    }

    @Test
    void controllerValidatesExpandedQueryParamAndReturns404ForMissingPlace() throws Exception {
        PlaceReadRepository repo = mock(PlaceReadRepository.class);
        PlaceQueryService queryService = new PlaceQueryService(repo);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PlaceController(queryService, mapper))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        PlaceResponse visible = new PlaceResponse("place-1", "Cafe", "cafe", List.of(),
                "ACTIVE", "ACTIVE", new PlaceResponse.Location("1 Lê Lợi", 10.77, 106.66),
                new PlaceResponse.Category("cafe", "Café"), List.of(), null, 0);
        when(repo.findVisibleById("place-1")).thenReturn(Optional.of(visible));
        when(repo.findVisibleById("missing")).thenReturn(Optional.empty());
        when(repo.attributes("place-1", false)).thenReturn(new PlaceAttributesResponse(
                "place-1",
                List.of(PlaceAttributesResponse.AttributeResult.advantage("drink-quality", "Chất lượng đồ uống", 4.6, 20, 0.9)),
                List.of(),
                false));
        when(repo.attributes("place-1", true)).thenReturn(new PlaceAttributesResponse(
                "place-1",
                List.of(PlaceAttributesResponse.AttributeResult.advantage("drink-quality", "Chất lượng đồ uống", 4.6, 20, 0.9)),
                List.of(),
                false));

        mvc.perform(get("/api/places/place-1/attributes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.placeId").value("place-1"))
                .andExpect(jsonPath("$.data.advantages[0].attributeId").value("drink-quality"))
                .andExpect(jsonPath("$.data.advantages[0].positiveRatio").value(0.9))
                .andExpect(jsonPath("$.data.advantages[0].negativeRatio").doesNotExist())
                .andExpect(jsonPath("$.data.hasMore").value(false));
        verify(repo).attributes("place-1", false);

        mvc.perform(get("/api/places/place-1/attributes").param("expanded", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasMore").value(false));
        verify(repo).attributes("place-1", true);

        mvc.perform(get("/api/places/place-1/attributes").param("expanded", "invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        mvc.perform(get("/api/places/place-1/attributes").param("expanded", ""))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/places/place-1/attributes").param("expanded", "true").param("expanded", "false"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/places/place-1/attributes").param("other", "1"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/places/missing/attributes"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));

        assertThatThrownBy(() -> queryService.attributes("missing", false))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
