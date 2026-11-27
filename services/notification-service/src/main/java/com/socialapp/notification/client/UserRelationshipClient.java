package com.socialapp.notification.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** user-service's private relationship endpoint; {@code blocked} covers a block in either direction. */
@FeignClient(name = "user-service", contextId = "notificationRelationshipClient")
public interface UserRelationshipClient {
    @GetMapping("/internal/users/relationship")
    Relationship get(@RequestParam("authorId") String authorId, @RequestParam("viewerId") String viewerId);

    record Relationship(boolean blocked, boolean friends) {}
}
