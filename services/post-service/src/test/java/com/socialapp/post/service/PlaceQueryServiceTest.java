package com.socialapp.post.service;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAmenitiesClient;
import com.socialapp.post.dto.PlacePatchRequest;
import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.repository.PlaceReadRepository;
import feign.FeignException;
import feign.Request;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PlaceQueryServiceTest {
    private final PlaceReadRepository repository = mock(PlaceReadRepository.class);
    private final FanpageAmenitiesClient amenitiesClient = mock(FanpageAmenitiesClient.class);
    private final PlaceQueryService service = new PlaceQueryService(repository);
    private final PlaceQueryService serviceWithAmenities = new PlaceQueryService(repository, amenitiesClient);

    @Test
    void splitsKeywordsOnUnicodeWhitespaceAndDropsDuplicates() {
        assertThat(PlaceQueryService.keywords(null)).isEmpty();
        assertThat(PlaceQueryService.keywords(" \t  ")).isEmpty();
        assertThat(PlaceQueryService.keywords("  Highlands \t Lê Lợi　Highlands "))
                .containsExactly("Highlands", "Lê", "Lợi");
        assertThat(PlaceQueryService.keywords("100%_\\")).containsExactly("100%_\\");
    }

    @Test
    void acceptsTenKeywordsAndRejectsMore() {
        assertThat(PlaceQueryService.keywords("1 2 3 4 5 6 7 8 9 10")).hasSize(10);
        assertThat(PlaceQueryService.keywords("1 1 1 1 1 1 1 1 1 1 1 1")).containsExactly("1");
        assertThatThrownBy(() -> PlaceQueryService.keywords("1 2 3 4 5 6 7 8 9 10 11"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void passesKeywordsToRepository() {
        when(repository.searchVisible(anyList(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        service.search(" cà  phê ", "cafe", 1, 5);
        verify(repository).searchVisible(List.of("cà", "phê"), "cafe", PageRequest.of(1, 5));
    }

    @Test
    void rejectsInvalidParametersBeforeQuerying() {
        assertThatThrownBy(() -> service.search("x".repeat(201), null, 0, 20)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.search("a", null, -1, 20)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.search("a", null, 0, 101)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.search("a", " ", 0, 20)).isInstanceOf(BadRequestException.class);
        verify(repository, never()).searchVisible(anyList(), eq(null), any());
    }

    @Test
    void passesMinRatingAndKeywordsToRepository() {
        when(repository.searchVisible(anyList(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        service.search("cà phê", "cafe", 4.5, 0, 10);
        verify(repository).searchVisible(List.of("cà", "phê"), "cafe", 4.5, PageRequest.of(0, 10));
    }

    @Test
    void rejectsOutOfBoundsAndNonFiniteMinRating() {
        for (double bad : new double[]{0.99, 0.0, -1.0, 5.01, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThatThrownBy(() -> service.search(null, null, bad, 0, 20))
                    .isInstanceOf(BadRequestException.class);
        }
        verify(repository, never()).searchVisible(anyList(), any(), any(), any());
        verify(repository, never()).searchVisible(anyList(), any(), any());

        when(repository.searchVisible(anyList(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));
        service.search(null, null, 1.0, 0, 20);
        service.search(null, null, 5.0, 0, 20);
        verify(repository).searchVisible(List.of(), null, 1.0, PageRequest.of(0, 20));
        verify(repository).searchVisible(List.of(), null, 5.0, PageRequest.of(0, 20));
    }

    @Test
    void validatesAttributeAndAmenitySyntaxDuplicatesAndMaxLimit() {
        for (String bad : new String[]{"", " ", "wifi,", ",wifi", "wifi,,parking", "x".repeat(256)}) {
            assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, List.of(bad), null, 0, 20))
                    .isInstanceOf(BadRequestException.class);
            assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, null, List.of(bad), 0, 20))
                    .isInstanceOf(BadRequestException.class);
        }
        List<String> twentyOneAttrs = IntStream.rangeClosed(1, 21).mapToObj(i -> "attr-" + i).toList();
        List<String> twentyOneAmenities = IntStream.rangeClosed(1, 21).mapToObj(i -> "amenity-" + i).toList();
        assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, twentyOneAttrs, null, 0, 20))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, null, twentyOneAmenities, 0, 20))
                .isInstanceOf(BadRequestException.class);

        verifyNoInteractions(amenitiesClient);
        verify(repository, never()).findExistingAttributeIds(any());
        verify(repository, never()).searchVisible(anyList(), any(), any(), anyList(), any(), any());

        when(amenitiesClient.getPlacesByAmenities(List.of("wifi", "parking")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(List.of("wifi", "parking"), List.of("p1")));
        when(repository.searchVisible(List.of(), null, null, List.of(), List.of("p1"), PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of()));

        serviceWithAmenities.search(null, null, null, null, List.of("WiFi,parking", "wifi"), 0, 20);
        verify(amenitiesClient).getPlacesByAmenities(List.of("wifi", "parking"));
    }

    @Test
    void rejectsUnknownAttributeIdsBeforeCallingFanpageOrSearchVisible() {
        when(repository.findExistingAttributeIds(List.of("drink-quality", "unknown-attr")))
                .thenReturn(Set.of("drink-quality"));

        assertThatThrownBy(() -> serviceWithAmenities.search(
                null, null, null, List.of("drink-quality", "unknown-attr"), List.of("wifi"), 0, 20))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("unknown-attr");

        verifyNoInteractions(amenitiesClient);
        verify(repository, never()).searchVisible(anyList(), any(), any(), anyList(), any(), any());
    }

    @Test
    void translatesFeignBadRequestToBadRequestAndOutageOrNullClientToServiceUnavailable() {
        Request dummyReq = Request.create(
                Request.HttpMethod.GET, "/internal/fanpages/places-by-amenities", Collections.emptyMap(), null, null, null);

        when(amenitiesClient.getPlacesByAmenities(List.of("unknown")))
                .thenThrow(new FeignException.BadRequest("400", dummyReq, null, null));
        assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, null, List.of("unknown"), 0, 20))
                .isInstanceOf(BadRequestException.class);

        when(amenitiesClient.getPlacesByAmenities(List.of("bad-direct")))
                .thenThrow(new BadRequestException("Unsupported amenity IDs: bad-direct"));
        assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, null, List.of("bad-direct"), 0, 20))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("bad-direct");

        when(amenitiesClient.getPlacesByAmenities(List.of("down-svc")))
                .thenThrow(new ServiceUnavailableException("down"));
        assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, null, List.of("down-svc"), 0, 20))
                .isInstanceOf(ServiceUnavailableException.class);

        when(amenitiesClient.getPlacesByAmenities(List.of("down-rt")))
                .thenThrow(new RuntimeException("timeout"));
        assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, null, List.of("down-rt"), 0, 20))
                .isInstanceOf(ServiceUnavailableException.class);

        when(amenitiesClient.getPlacesByAmenities(List.of("null-resp")))
                .thenReturn(null);
        assertThatThrownBy(() -> serviceWithAmenities.search(null, null, null, null, List.of("null-resp"), 0, 20))
                .isInstanceOf(ServiceUnavailableException.class);

        assertThatThrownBy(() -> service.search(null, null, null, null, List.of("wifi"), 0, 20))
                .isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void shortCircuitsEmptyAmenityPlaceIdsWithoutCallingRepository() {
        when(amenitiesClient.getPlacesByAmenities(List.of("wifi")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(List.of("wifi"), List.of()));

        var page = serviceWithAmenities.search(null, null, null, null, List.of("wifi"), 0, 12);
        assertThat(page.content()).isEmpty();
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(12);
        assertThat(page.totalElements()).isZero();
        assertThat(page.totalPages()).isZero();
        assertThat(page.last()).isTrue();
        verify(repository, never()).searchVisible(anyList(), any(), any(), anyList(), any(), any());
    }

    @Test
    void dispatchesSixArgSearchVisibleWhenAttributesOrAmenitiesPresent() {
        when(repository.findExistingAttributeIds(List.of("drink-quality")))
                .thenReturn(Set.of("drink-quality"));
        when(amenitiesClient.getPlacesByAmenities(List.of("wifi")))
                .thenReturn(new FanpageAmenitiesClient.PlacesByAmenitiesResponse(List.of("wifi"), List.of("p1", "p2", "p1")));
        when(repository.searchVisible(
                List.of("cafe"), "cafe", 4.0, List.of("drink-quality"), List.of("p1", "p2"), PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of()));

        serviceWithAmenities.search("cafe", "cafe", 4.0, List.of("drink-quality"), List.of("wifi"), 0, 10);
        verify(repository).searchVisible(
                List.of("cafe"), "cafe", 4.0, List.of("drink-quality"), List.of("p1", "p2"), PageRequest.of(0, 10));
    }

    @Test
    void updatePlace_acceptsAdminAndRoleAdminWhileRejectingNonAdmin() {
        PlacePatchRequest patch = new PlacePatchRequest("Updated Name", null, null, null, null);
        PlaceResponse expected = new PlaceResponse(
                "p1", "Updated Name", "cafe", List.of(), "ACTIVE", "ACTIVE",
                new PlaceResponse.Location("1 Le Loi", null, null),
                new PlaceResponse.Category("cafe", "Cafe"), List.of());
        when(repository.update("p1", patch)).thenReturn(expected);
        try {
            CurrentUserContext.setForTests("user-1", List.of("USER"));
            assertThatThrownBy(() -> service.updatePlace("p1", patch))
                    .isInstanceOf(ForbiddenException.class);

            CurrentUserContext.setForTests("admin-1", List.of("ROLE_ADMIN"));
            assertThat(service.updatePlace("p1", patch)).isEqualTo(expected);
            verify(repository).update("p1", patch);
        } finally {
            CurrentUserContext.clearForTests();
        }
    }
}
