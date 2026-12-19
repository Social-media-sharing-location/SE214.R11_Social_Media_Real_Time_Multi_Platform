package com.socialapp.chat.dto;

import java.time.Instant;
import java.util.List;

/**
 * STOMP read-receipt event pushed to {@code /user/queue/read-receipts} when a participant
 * with {@code readReceiptsEnabled == true} (or a Fanpage identity) marks messages read (C-12).
 */
public record ChatReadReceiptEvent(
        String conversationId,
        String readerId,
        Instant readAt,
        List<String> messageIds) {
}
