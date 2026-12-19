package com.socialapp.feed.service;

import com.socialapp.feed.dto.FeedReason;
import com.socialapp.feed.dto.PostDto;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** The formula with numbers worked out by hand. */
class FeedRankerTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");
    private final FeedRanker ranker = new FeedRanker(1.5, 0.8, 0.5);

    @Test
    void scoreMatchesTheHandWorkedExample() {
        // 1 hour old, no interaction: 1 / 3^1.5
        assertThat(ranker.score(post("a", 1, 0, 0), false, NOW)).isCloseTo(0.19245, within(0.00001));
        // A friend's good review, 2 hours, 2 reactions, 1 comment: (1 + ln 5) / 4^1.5 * 1.5
        PostDto friendReview = post("b", 2, 2, 1).withFeedReason(FeedReason.FRIEND_RATED);
        assertThat(ranker.score(friendReview, false, NOW)).isCloseTo(0.48927, within(0.00001));
        // New, 2 reactions, already seen: (1 + ln 3) / 2^1.5 * 0.3
        assertThat(ranker.score(post("c", 0, 2, 0), true, NOW)).isCloseTo(0.22259, within(0.00001));
    }

    @Test
    void reasonDecidesTheOrderOfOtherwiseEqualPosts() {
        List<PostDto> ranked = ranker.rank(List.of(
                post("stranger", 1, 0, 0).withFeedReason(FeedReason.DISCOVER),
                post("liked", 1, 0, 0).withFeedReason(FeedReason.FRIEND_LIKED),
                post("network", 1, 0, 0),
                post("friend-review", 1, 0, 0).withFeedReason(FeedReason.FRIEND_RATED)), Set.of(), NOW);

        assertThat(ranked).extracting(PostDto::id).containsExactly("friend-review", "network", "liked", "stranger");
    }

    @Test
    void aPopularStrangerPostCanStillPassAQuietOldNetworkPost() {
        List<PostDto> ranked = ranker.rank(List.of(
                post("network", 48, 0, 0),
                post("stranger", 1, 20, 10).withFeedReason(FeedReason.DISCOVER)), Set.of(), NOW);

        assertThat(ranked).extracting(PostDto::id).containsExactly("stranger", "network");
    }

    @Test
    void ageCountsFromPublicationNotFromWriting() {
        // Written 9 days ago, published an hour ago when its place was approved.
        PostDto waited = new PostDto("waited", "author", "c", List.of(), "PUBLIC", List.of(), null, null, null,
                0, 0, false, 0, NOW.minus(Duration.ofDays(9)), null, "REVIEW", null, "place", null, "PUBLISHED",
                NOW.minus(Duration.ofHours(1)), null, null, null, null, null, null, null, null);

        assertThat(ranker.rank(List.of(post("two-hours", 2, 0, 0), waited), Set.of(), NOW))
                .extracting(PostDto::id).containsExactly("waited", "two-hours");
    }

    @Test
    void equalScoresKeepOneStableOrderAndAFutureClockIsNotABoost() {
        assertThat(ranker.rank(List.of(post("b", 1, 0, 0), post("a", 1, 0, 0)), Set.of(), NOW))
                .extracting(PostDto::id).containsExactly("a", "b");
        assertThat(ranker.score(post("future", -5, 0, 0), false, NOW))
                .isEqualTo(ranker.score(post("now", 0, 0, 0), false, NOW));
    }

    private static PostDto post(String id, int hoursOld, long reactions, long comments) {
        return new PostDto(id, "author", "content", List.of(), "PUBLIC", List.of(), null, null, null,
                comments, reactions, false, 0, NOW.minus(Duration.ofHours(hoursOld)));
    }
}
