package com.socialapp.chat.dto;

/** Body of POST /api/chat/requests. {@code fanpageId} is set to send on behalf of an Official Fanpage (SE214-44). */
public record SendChatRequest(String recipientId, String fanpageId, String note) {

    public SendChatRequest(String recipientId, String fanpageId) {
        this(recipientId, fanpageId, null);
    }
}
