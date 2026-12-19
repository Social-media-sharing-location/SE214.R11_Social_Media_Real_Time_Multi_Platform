package com.socialapp.post.controller;

import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.post.dto.PostView;
import com.socialapp.post.entity.Post;
import com.socialapp.post.service.PostService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

/** Internal API; no /api route is configured for it at the public gateway. */
@Hidden
@RestController
@RequestMapping("/internal/posts")
@RequiredArgsConstructor
public class InternalPostAccessController {

    private final PostService postService;

    @GetMapping("/media-access")
    public boolean mediaAccess(@RequestParam String mediaUrl,
                               @RequestParam String ownerId,
                               @RequestParam(required = false, defaultValue = "") String viewerId) {
        return postService.canReadMedia(mediaUrl, ownerId, viewerId);
    }

    @GetMapping("/proposal-media-access")
    public boolean proposalMediaAccess(@RequestParam String mediaId) {
        return postService.isProposalImage(mediaId);
    }

    /** Used once per file by the media-service legacy migration; returns the rows changed. */
    @org.springframework.web.bind.annotation.PostMapping("/media-references")
    public int rewriteMediaReference(@RequestParam String from, @RequestParam String to) {
        return postService.rewriteMediaReference(from, to);
    }

    @GetMapping("/{id}/comment-access")
    public ContentAccessResponse commentAccess(@PathVariable String id, @RequestParam String viewerId) {
        return postService.commentAccess(id, viewerId);
    }

    @GetMapping("/author/{authorId}/recent")
    public ApiResponse<List<Post>> recentByAuthor(@PathVariable String authorId, @RequestParam String viewerId,
                                                  @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.success(postService.getRecentVisibleByAuthor(authorId, viewerId, limit));
    }

    @GetMapping("/recent-public-reviews")
    public List<String> recentPublicReviews(@RequestParam String viewerId,
                                            @RequestParam(defaultValue = "30") int limit) {
        return postService.getRecentPublicReviewIds(viewerId, limit);
    }

    @GetMapping("/{id}/comment-read-access")
    public ContentAccessResponse commentReadAccess(@PathVariable String id, @RequestParam String viewerId) {
        return postService.commentReadAccess(id, viewerId);
    }

    @GetMapping("/batch")
    public ApiResponse<List<PostView>> batch(@RequestParam String ids, @RequestParam String viewerId) {
        List<String> idList = Arrays.stream(ids.split(","))
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .toList();
        return ApiResponse.success(postService.getVisiblePostViewsByIds(idList, viewerId));
    }
}
