package com.socialapp.notification.client;

import com.socialapp.common.dto.ContentAccessResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** post-service's private read check: privacy, publication state and Place block, evaluated now. */
@FeignClient(name = "post-service", contextId = "notificationPostReadAccessClient")
public interface PostReadAccessClient {
    @GetMapping("/internal/posts/{id}/comment-read-access")
    ContentAccessResponse check(@PathVariable("id") String postId, @RequestParam("viewerId") String viewerId);
}
