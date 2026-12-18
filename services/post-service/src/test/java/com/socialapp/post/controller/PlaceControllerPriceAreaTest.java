package com.socialapp.post.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.post.dto.AreaResponse;
import com.socialapp.post.dto.OutingVenueFacts;
import com.socialapp.post.dto.PlacePatchRequest;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.service.PlaceQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PlaceControllerPriceAreaTest {
    private PlaceQueryService placeQueryService;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        placeQueryService = mock(PlaceQueryService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new PlaceController(placeQueryService, new ObjectMapper()),
                        new AreaController(placeQueryService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void acceptsVerifiedVenueFactsAndRejectsInvalidCapacity() throws Exception {
        var facts = new OutingVenueFacts(30, true, 70000);
        when(placeQueryService.replaceOutingFacts("p1", facts)).thenReturn(facts);
        mvc.perform(put("/api/places/p1/outing-facts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capacity\":30,\"wheelchairAccessible\":true,\"maxSpendPerPerson\":70000}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.capacity").value(30));
        mvc.perform(put("/api/places/p1/outing-facts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capacity\":-1}")).andExpect(status().isBadRequest());

        PlaceResponse withFacts = new PlaceResponse(
                "p1", "Cafe", "cafe", List.of(), "ACTIVE", "ACTIVE",
                new PlaceResponse.Location("1 Lê Lợi", 10.77, 106.7),
                new PlaceResponse.Category("cafe", "Café"), List.of(), null, 0,
                null, null, "MODERATE", new PlaceResponse.Area("hcm-quan-1", "Quận 1", "TP.HCM"),
                null, facts);
        when(placeQueryService.getPlace("p1")).thenReturn(withFacts);
        mvc.perform(get("/api/places/p1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outingFacts.capacity").value(30))
                .andExpect(jsonPath("$.data.outingFacts.wheelchairAccessible").value(true))
                .andExpect(jsonPath("$.data.outingFacts.maxSpendPerPerson").value(70000));
    }

    @Test
    void listsCanonicalAreas() throws Exception {
        when(placeQueryService.listAreas()).thenReturn(List.of(
                new AreaResponse("hcm-quan-1", "Quận 1", "TP.HCM"),
                new AreaResponse("dn-hai-chau", "Hải Châu", "Đà Nẵng")));

        mvc.perform(get("/api/areas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value("hcm-quan-1"))
                .andExpect(jsonPath("$.data[1].city").value("Đà Nẵng"));
    }

    @Test
    void forwardsPriceLevelsAndAreaIdsAndRejectsExcessOrOutOfScopeParams() throws Exception {
        when(placeQueryService.search(
                null, null, null, List.of(), List.of(),
                List.of("budget", "MODERATE", "BUDGET"), List.of("hcm-quan-1", "dl-da-lat"), 0, 20))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0L, 0, true));

        mvc.perform(get("/api/places")
                        .param("priceLevels", "budget,MODERATE", "BUDGET")
                        .param("areaIds", "HCM-Quan-1,dl-da-lat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(placeQueryService).search(
                null, null, null, List.of(), List.of(),
                List.of("budget", "MODERATE", "BUDGET"), List.of("hcm-quan-1", "dl-da-lat"), 0, 20);

        String twentyOneRepeatedPrices = String.join(",", Collections.nCopies(21, "BUDGET"));
        mvc.perform(get("/api/places").param("priceLevels", twentyOneRepeatedPrices))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/places").param("priceLevels", "BUDGET,"))
                .andExpect(status().isBadRequest());
        for (String outOfScope : new String[]{"minPrice", "maxPrice", "priceRange", "priceLevel", "area", "district", "radius"}) {
            mvc.perform(get("/api/places").param(outOfScope, "1"))
                    .andExpect(status().isBadRequest());
        }
        verify(placeQueryService, never()).search(any(), any(), any(), any(), any(),
                eq(List.of(twentyOneRepeatedPrices)), any(), eq(0), eq(20));
    }

    @Test
    void forwardsAndValidatesPriceLevelAndAreaIdOnPatch() throws Exception {
        PlaceResponse patched = new PlaceResponse(
                "p1", "Cafe", "cafe", List.of(), "ACTIVE", "ACTIVE",
                new PlaceResponse.Location("1 Lê Lợi", null, null),
                new PlaceResponse.Category("cafe", "Café"), List.of(), null, 0,
                "UPSCALE", new PlaceResponse.Area("hcm-quan-1", "Quận 1", "TP.HCM"));
        when(placeQueryService.updatePlace("p1", new PlacePatchRequest(null, null, null, null, null, "UPSCALE", "hcm-quan-1")))
                .thenReturn(patched);

        mvc.perform(patch("/api/places/p1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priceLevel\":\"UPSCALE\",\"areaId\":\"hcm-quan-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.priceLevel").value("UPSCALE"))
                .andExpect(jsonPath("$.data.area.id").value("hcm-quan-1"));

        mvc.perform(patch("/api/places/p1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priceLevel\":123}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/places/p1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":null}"))
                .andExpect(status().isBadRequest());
        verify(placeQueryService, never()).updatePlace(eq("p1"), eq(new PlacePatchRequest(null, null, null, null, null, "123", null)));

        PlacePatchRequest clearPatch = new PlacePatchRequest(null, null, null, null, null, null, null, true, true);
        PlaceResponse cleared = new PlaceResponse(
                "p1", "Cafe", "cafe", List.of(), "ACTIVE", "ACTIVE",
                new PlaceResponse.Location("1 Lê Lợi", null, null),
                new PlaceResponse.Category("cafe", "Café"), List.of(), null, 0,
                null, null);
        when(placeQueryService.updatePlace("p1", clearPatch)).thenReturn(cleared);

        mvc.perform(patch("/api/places/p1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priceLevel\":null,\"areaId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.priceLevel").doesNotExist())
                .andExpect(jsonPath("$.data.area").doesNotExist());
        verify(placeQueryService).updatePlace("p1", clearPatch);
    }
}
