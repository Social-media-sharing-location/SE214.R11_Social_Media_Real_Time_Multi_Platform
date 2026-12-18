package com.socialapp.feed.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * If user-service is unreachable, a personal post simply doesn't fan out to
 * friends or followers this time — it still lands in the author's own feed.
 * Degrading to an empty audience is strictly better than failing the whole
 * Kafka listener (which would otherwise retry/redeliver the same event repeatedly).
 */
@Slf4j
@Component
public class UserClientFallbackFactory implements FallbackFactory<UserClient> {

    @Override
    public UserClient create(Throwable cause) {
        return new UserClient() {
            @Override
            public List<String> getFriendIds(String id) {
                log.warn("user-service unavailable while resolving friend-ids ({})", cause.getClass().getSimpleName());
                return Collections.emptyList();
            }

            @Override
            public List<String> getFollowerIds(String id) {
                log.warn("user-service unavailable while resolving follower-ids for {}: {}", id, cause.getMessage());
                return Collections.emptyList();
            }
        };
    }
}
