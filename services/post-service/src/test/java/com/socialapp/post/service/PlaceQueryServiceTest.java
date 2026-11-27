package com.socialapp.post.service;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.post.repository.PlaceReadRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlaceQueryServiceTest {
    private final PlaceReadRepository repository = mock(PlaceReadRepository.class);
    private final PlaceQueryService service = new PlaceQueryService(repository);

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
}
