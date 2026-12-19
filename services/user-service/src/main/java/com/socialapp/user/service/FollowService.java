package com.socialapp.user.service;

import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.event.FollowEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.user.dto.FollowStatusResponse;
import com.socialapp.user.dto.UserProfileResponse;
import com.socialapp.user.entity.Follow;
import com.socialapp.user.entity.Block;
import com.socialapp.user.entity.UserProfile;
import com.socialapp.user.repository.BlockRepository;
import com.socialapp.user.repository.FollowRepository;
import com.socialapp.user.repository.UserProfileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A follow graph independent of friendship: you can follow someone (see
 * their public posts surface more) without being their friend, and you can
 * unfollow a friend without unfriending them. Friendship and follow are
 * kept in sync in one direction only — accepting a friend request
 * auto-follows both ways (see {@link #autoFollowBothDirections}) — but
 * unfollowing never touches the friendship, and removing a friendship never
 * touches follows.
 */
@Service
public class FollowService {

    /** Dedicated topic so unfollow events can trigger feed eviction without emitting follow notifications. */
    public static final String UNFOLLOW_TOPIC = KafkaTopics.UNFOLLOW;

    private final FollowRepository followRepository;
    private final BlockRepository blockRepository;
    private final UserProfileRepository userProfileRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public FollowService(
            FollowRepository followRepository,
            BlockRepository blockRepository,
            KafkaTemplate<String, Object> kafkaTemplate) {
        this(followRepository, blockRepository, null, kafkaTemplate);
    }

    @Autowired
    public FollowService(
            FollowRepository followRepository,
            BlockRepository blockRepository,
            UserProfileRepository userProfileRepository,
            KafkaTemplate<String, Object> kafkaTemplate) {
        this.followRepository = followRepository;
        this.blockRepository = blockRepository;
        this.userProfileRepository = userProfileRepository;
        this.kafkaTemplate = kafkaTemplate;
    }

    @Transactional
    public void follow(String currentUserId, String targetId) {
        requireAuth(currentUserId);
        if (currentUserId.equals(targetId)) {
            throw new ConflictException("Cannot follow yourself");
        }
        if (followRepository.existsByFollowerIdAndFolloweeId(currentUserId, targetId)) {
            return;
        }
        if (blockRepository.existsEitherDirection(currentUserId, targetId)) {
            throw new ConflictException("Cannot follow; a block exists between these users");
        }
        followRepository.save(Follow.builder().followerId(currentUserId).followeeId(targetId).build());
        FollowEvent event = new FollowEvent(currentUserId, targetId, Instant.now());
        AfterCommit.run(() -> kafkaTemplate.send(KafkaTopics.FOLLOW, event));
    }

    @Transactional
    public void unfollow(String currentUserId, String targetId) {
        requireAuth(currentUserId);
        followRepository.findByFollowerIdAndFolloweeId(currentUserId, targetId)
                .ifPresent(existing -> {
                    followRepository.delete(existing);
                    // Published on UNFOLLOW_TOPIC (not KafkaTopics.FOLLOW) so feed-service can evict
                    // stale feed items without triggering follow notifications or feed backfill.
                    FollowEvent event = new FollowEvent(currentUserId, targetId, Instant.now());
                    AfterCommit.run(() -> kafkaTemplate.send(UNFOLLOW_TOPIC, event));
                });
    }

    public FollowStatusResponse status(String currentUserId, String targetId) {
        boolean following = currentUserId != null
                && followRepository.existsByFollowerIdAndFolloweeId(currentUserId, targetId);
        long followerCount = followRepository.countByFolloweeId(targetId);
        long followingCount = followRepository.countByFollowerId(targetId);
        return new FollowStatusResponse(following, followerCount, followingCount);
    }

    /**
     * Paginated list of active users the authenticated caller is following, excluding blocked users
     * in either direction (C-15).
     */
    public PageResponse<UserProfileResponse> listFollowing(String currentUserId, Pageable pageable) {
        requireAuth(currentUserId);
        Pageable effectivePageable = (pageable == null || pageable.getSort().isUnsorted())
                ? org.springframework.data.domain.PageRequest.of(
                        pageable == null ? 0 : pageable.getPageNumber(),
                        pageable == null ? 20 : pageable.getPageSize(),
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"))
                : pageable;
        Page<Follow> page = followRepository.findActiveFollowing(currentUserId, effectivePageable);
        List<String> followeeIds = page.getContent().stream()
                .map(Follow::getFolloweeId)
                .distinct()
                .collect(Collectors.toList());
        Map<String, UserProfile> profilesById = (followeeIds.isEmpty() || userProfileRepository == null)
                ? Map.of()
                : userProfileRepository.findByIdIn(followeeIds).stream()
                        .collect(Collectors.toMap(UserProfile::getId, p -> p));
        List<UserProfileResponse> content = followeeIds.stream()
                .map(profilesById::get)
                .filter(Objects::nonNull)
                .map(UserProfileResponse::from)
                .collect(Collectors.toList());
        return PageResponse.from(new PageImpl<>(content, effectivePageable, page.getTotalElements()));
    }

    /**
     * Feed audience for a user's posts: everyone following them, minus anyone on either
     * side of a block (a block placed after the follow does not delete the follow row).
     * Following grants no Friend access; post-service still decides per post.
     */
    public List<String> followerIds(String userId) {
        Set<String> blocked = blockRepository.findByBlockerIdOrBlockedId(userId, userId).stream()
                .map(block -> userId.equals(block.getBlockerId()) ? block.getBlockedId() : block.getBlockerId())
                .collect(Collectors.toSet());
        return followRepository.findAllByFolloweeId(userId).stream()
                .map(Follow::getFollowerId)
                .filter(id -> !blocked.contains(id))
                .distinct()
                .toList();
    }

    /**
     * Called from FriendshipService when a friend request is accepted. Saves any missing follow
     * directions and publishes {@link FollowEvent}s after commit so feed-service backfills both feeds (C-10).
     */
    @Transactional
    public void autoFollowBothDirections(String userA, String userB) {
        if (!followRepository.existsByFollowerIdAndFolloweeId(userA, userB)) {
            followRepository.save(Follow.builder().followerId(userA).followeeId(userB).build());
            FollowEvent event = new FollowEvent(userA, userB, Instant.now());
            AfterCommit.run(() -> kafkaTemplate.send(KafkaTopics.FOLLOW, event));
        }
        if (!followRepository.existsByFollowerIdAndFolloweeId(userB, userA)) {
            followRepository.save(Follow.builder().followerId(userB).followeeId(userA).build());
            FollowEvent event = new FollowEvent(userB, userA, Instant.now());
            AfterCommit.run(() -> kafkaTemplate.send(KafkaTopics.FOLLOW, event));
        }
    }

    private void requireAuth(String currentUserId) {
        if (currentUserId == null) {
            throw new UnauthorizedException("Not authenticated");
        }
    }
}
