package com.socialapp.user.controller;

import com.socialapp.user.dto.RecommendationRelationships;
import com.socialapp.user.dto.RelationshipAccessResponse;
import com.socialapp.user.service.FollowService;
import com.socialapp.user.service.FriendshipService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Private service network only; the public Gateway has no /internal route. */
@Hidden
@RestController
@RequestMapping("/internal/users")
@RequiredArgsConstructor
public class InternalRelationshipController {
    private final FriendshipService friendships;
    private final FollowService follows;

    @GetMapping("/relationship")
    public RelationshipAccessResponse get(@RequestParam String authorId, @RequestParam String viewerId) {
        return friendships.relationshipAccess(authorId, viewerId);
    }

    @GetMapping("/{id}/friend-ids")
    public List<String> friendIds(@PathVariable String id) {
        return friendships.friendIds(id);
    }

    @GetMapping("/{id}/follower-ids")
    public List<String> followerIds(@PathVariable String id) {
        return follows.followerIds(id);
    }

    @GetMapping("/recommendation-relationships")
    public RecommendationRelationships recommendationRelationships(@RequestParam String viewerId) {
        return friendships.recommendationRelationships(viewerId);
    }
}
