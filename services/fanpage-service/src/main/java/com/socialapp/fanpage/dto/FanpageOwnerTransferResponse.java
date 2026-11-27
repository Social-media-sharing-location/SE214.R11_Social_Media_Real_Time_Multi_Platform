package com.socialapp.fanpage.dto;

import com.socialapp.fanpage.entity.AdminRole;

import java.time.Instant;

public record FanpageOwnerTransferResponse(
        String pageId,
        String previousOwnerId,
        String newOwnerId,
        AdminRole previousOwnerNewRole,
        String transferredBy,
        String reason,
        Instant transferredAt
) {
}
