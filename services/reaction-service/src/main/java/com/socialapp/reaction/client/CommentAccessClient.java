package com.socialapp.reaction.client;

import com.socialapp.common.dto.ContentAccessResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "comment-service")
public interface CommentAccessClient {
    /** New interactions on a comment: parent privacy, Place status and block are enforced. */
    @GetMapping("/internal/comments/{id}/reaction-access")
    ContentAccessResponse check(@PathVariable("id") String id, @RequestParam("viewerId") String viewerId);

    /** Reaction history on a comment: parent privacy only, so a closed Place stays readable. */
    @GetMapping("/internal/comments/{id}/reaction-read-access")
    ContentAccessResponse checkRead(@PathVariable("id") String id, @RequestParam("viewerId") String viewerId);
}
