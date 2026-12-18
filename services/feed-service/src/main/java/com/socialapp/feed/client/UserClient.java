package com.socialapp.feed.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;

@FeignClient(name = "user-service", fallbackFactory = UserClientFallbackFactory.class)
public interface UserClient {

    @GetMapping("/internal/users/{id}/friend-ids")
    List<String> getFriendIds(@PathVariable("id") String id);

    /** Followers of a user, already excluding anyone on either side of a block. */
    @GetMapping("/internal/users/{id}/follower-ids")
    List<String> getFollowerIds(@PathVariable("id") String id);
}
