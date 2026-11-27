package com.socialapp.chat.dto;

/** Sent to /user/queue/errors when a STOMP message is refused; nothing was stored or broadcast (SE214-44). */
public record ChatSendError(
        String conversationId,
        String clientMessageId,
        int status,
        String code,
        String message
) {
}
