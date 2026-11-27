package com.socialapp.notification.client;

import com.socialapp.common.dto.ContentAccessResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** comment-service's private read check: the comment exists and its Post is readable by the viewer. */
@FeignClient(name = "comment-service", contextId = "notificationCommentReadAccessClient")
public interface CommentReadAccessClient {
    @GetMapping("/internal/comments/{id}/reaction-read-access")
    ContentAccessResponse check(@PathVariable("id") String commentId, @RequestParam("viewerId") String viewerId);
}
