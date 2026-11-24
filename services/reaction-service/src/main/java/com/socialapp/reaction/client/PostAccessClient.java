package com.socialapp.reaction.client;

import com.socialapp.common.dto.ContentAccessResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "post-service")
public interface PostAccessClient {
    /** New interactions: privacy, Place status and block are all enforced. */
    @GetMapping("/internal/posts/{id}/comment-access")
    ContentAccessResponse check(@PathVariable("id") String id, @RequestParam("viewerId") String viewerId);

    /** Reaction history: privacy only, so a closed Place stays readable. */
    @GetMapping("/internal/posts/{id}/comment-read-access")
    ContentAccessResponse checkRead(@PathVariable("id") String id, @RequestParam("viewerId") String viewerId);
}
