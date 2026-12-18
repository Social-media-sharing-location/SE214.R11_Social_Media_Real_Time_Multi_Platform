package com.socialapp.fanpage.controller;

import com.socialapp.fanpage.service.FanpageChatAccessService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Private service-to-service endpoints used by chat-service to verify Official Fanpage status
 * and current manager roles for Fanpage chat requests and live delivery (SE214-44).
 */
@Hidden
@RestController
@RequestMapping("/internal/fanpages")
@RequiredArgsConstructor
public class InternalFanpageChatController {

    private final FanpageChatAccessService chatAccessService;

    @GetMapping("/{fanpageId}/chat-access")
    public FanpageChatAccessService.ChatAccess chatAccess(
            @PathVariable String fanpageId,
            @RequestParam String userId) {
        return chatAccessService.chatAccess(fanpageId, userId);
    }

    @GetMapping("/{fanpageId}/chat-managers")
    public List<String> chatManagers(@PathVariable String fanpageId) {
        return chatAccessService.chatManagers(fanpageId);
    }
}
