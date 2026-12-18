package com.socialapp.chat.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** user-service's private relationship endpoint; {@code blocked} covers a block in either direction. */
@FeignClient(name = "user-service", contextId = "chatRelationshipClient")
public interface UserRelationshipClient {
    @GetMapping("/internal/users/relationship")
    Relationship get(@RequestParam("authorId") String authorId, @RequestParam("viewerId") String viewerId);

    @GetMapping("/internal/users/{id}/read-receipts")
    ReadReceipts readReceipts(@PathVariable("id") String userId);

    record Relationship(boolean blocked, boolean friends) {}

    record ReadReceipts(boolean readReceiptsEnabled) {}
}
