package com.socialapp.feed.service;

import com.socialapp.common.event.ReactionEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FriendLikesTest {

    private static final Instant AT = Instant.parse("2026-12-19T12:00:00Z");
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private ZSetOperations<String, String> likes;
    private FriendLikes friendLikes;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        likes = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(likes);
        friendLikes = new FriendLikes(redis);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIKE", "LOVE", "HAHA", "WOW"})
    void aPositiveReactionIsRememberedInABoundedExpiringList(String type) {
        friendLikes.record(event("POST", type, false));

        verify(likes).add("feed:likes:friend", "post-1", AT.toEpochMilli());
        verify(likes).removeRange("feed:likes:friend", 0, -51);
        verify(redis).expire("feed:likes:friend", Duration.ofDays(30));
    }

    @Test
    void anUnlikeOrAChangeToASadReactionForgetsThePost() {
        friendLikes.record(event("POST", "LIKE", true));
        friendLikes.record(event("POST", "ANGRY", false));

        verify(likes, org.mockito.Mockito.times(2)).remove("feed:likes:friend", "post-1");
        verify(likes, never()).add(any(), any(), anyDouble());
    }

    @Test
    void reactionsOnCommentsAreIgnored() {
        friendLikes.record(event("COMMENT", "LIKE", false));

        verifyNoInteractions(likes);
    }

    @Test
    void likesOfAllFriendsMergeNewestFirst() {
        when(redis.executePipelined(any(SessionCallback.class))).thenReturn(List.of(
                Set.of(like("old", 1), like("shared", 2)), Set.of(like("shared", 9), like("middle", 5))));

        assertThat(friendLikes.likedBy(List.of("f1", "f2"))).containsExactly("shared", "middle", "old");
    }

    @Test
    void noFriendsOrAnUnavailableRedisGivesNoLikes() {
        assertThat(friendLikes.likedBy(List.of())).isEmpty();
        when(redis.executePipelined(any(SessionCallback.class))).thenThrow(new RedisConnectionFailureException("down"));
        assertThat(friendLikes.likedBy(List.of("f1"))).isEmpty();
    }

    private static ReactionEvent event(String target, String type, boolean removed) {
        return new ReactionEvent("r", target, "post-1", "owner", "friend", type, removed, AT);
    }

    private static ZSetOperations.TypedTuple<String> like(String id, double at) {
        return new DefaultTypedTuple<>(id, at);
    }
}
