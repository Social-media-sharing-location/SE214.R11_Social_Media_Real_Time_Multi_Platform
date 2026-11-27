package com.socialapp.chat.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** Internal fanpage-service lookups for Official Fanpage messaging (SE214-44). */
@FeignClient(name = "fanpage-service", contextId = "chatFanpageClient")
public interface ChatFanpageClient {

    @GetMapping("/internal/fanpages/{fanpageId}/chat-access")
    ChatAccess chatAccess(@PathVariable("fanpageId") String fanpageId, @RequestParam("userId") String userId);

    /** Users who currently manage {@code fanpageId}; empty when it is not Official. */
    @GetMapping("/internal/fanpages/{fanpageId}/chat-managers")
    List<String> chatManagers(@PathVariable("fanpageId") String fanpageId);

    record ChatAccess(boolean official, boolean manager) {
    }
}
