package com.socialapp.post.service;

import com.socialapp.post.dto.PlaceResponse;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlaceScoreQueryTest {
    private final PlaceReadRepository places = mock(PlaceReadRepository.class);
    private final PlaceScoreRepository scores = mock(PlaceScoreRepository.class);
    private final PlaceQueryService service = new PlaceQueryService(places);

    private static PlaceResponse place(String id) {
        return new PlaceResponse(id, "Cafe", "food", List.of(), "ACTIVE", "ACTIVE", new PlaceResponse.Location(null, null, null));
    }

    @Test
    void placeExposesWeightedScoreAndReviewCount() {
        service.setScores(scores);
        when(places.findVisibleById("a")).thenReturn(Optional.of(place("a")));
        when(scores.publishedReviews(List.of("a"))).thenReturn(Map.of("a", List.of(
                new ReviewScoring.ReviewInput("r1", "alice", Instant.EPOCH, "PUBLISHED", 5, 1, 3.0),
                new ReviewScoring.ReviewInput("r2", "bob", Instant.EPOCH, "PUBLISHED", 2, 0, null))));
        var result = service.getPlace("a");
        assertThat(result.reviewCount()).isEqualTo(2);
        assertThat(result.rating()).isEqualTo(ReviewScoring.round(10.0 / 3));
    }

    @Test
    void placeWithoutReviewsHasNullRatingInSearchToo() {
        service.setScores(scores);
        when(places.searchVisible(any(), any(), eq(PageRequest.of(0, 20))))
                .thenReturn(new PageImpl<>(List.of(place("a")), PageRequest.of(0, 20), 1));
        when(scores.publishedReviews(List.of("a"))).thenReturn(Map.of());
        var page = service.search(null, null, 0, 20);
        assertThat(page.content()).singleElement().satisfies(found -> {
            assertThat(found.rating()).isNull();
            assertThat(found.reviewCount()).isZero();
        });
    }
}
