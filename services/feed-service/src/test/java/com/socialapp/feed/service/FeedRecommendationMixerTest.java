package com.socialapp.feed.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class FeedRecommendationMixerTest {
    @Test
    void fillsThreeOfEveryTenSlotsWithoutStartingWithTaste() {
        var followed = ids("followed", 14);
        var taste = ids("taste", 6);

        var mixed = FeedRecommendationMixer.mix(followed, taste, 0.30);

        assertThat(mixed.subList(0, 10)).containsExactly(
                "followed0", "followed1", "followed2", "taste0", "followed3",
                "followed4", "taste1", "followed5", "followed6", "taste2");
        assertThat(mixed.subList(10, 20)).containsExactly(
                "followed7", "followed8", "followed9", "taste3", "followed10",
                "followed11", "taste4", "followed12", "followed13", "taste5");
        assertThat(mixed).doesNotHaveDuplicates();
    }

    @Test
    void honorsTheRatioAndContinuesWhenEitherPoolEnds() {
        assertThat(FeedRecommendationMixer.mix(ids("f", 2), ids("t", 3), 0.5))
                .containsExactly("f0", "t0", "f1", "t1", "t2");
        assertThat(FeedRecommendationMixer.mix(ids("f", 3), ids("t", 1), 0.5))
                .containsExactly("f0", "t0", "f1", "f2");
        assertThat(FeedRecommendationMixer.mix(List.of(), ids("t", 2), 0.30))
                .containsExactly("t0", "t1");
        assertThat(FeedRecommendationMixer.mix(ids("f", 2), ids("t", 2), 0))
                .containsExactly("f0", "f1");
    }

    private List<String> ids(String prefix, int count) {
        return IntStream.range(0, count).mapToObj(index -> prefix + index).toList();
    }
}
