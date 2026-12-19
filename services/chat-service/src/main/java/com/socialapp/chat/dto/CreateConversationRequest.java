package com.socialapp.chat.dto;

import java.util.List;

/** {@code name} is required when creating a GROUP conversation and ignored for PRIVATE. */
public record CreateConversationRequest(List<String> participantIds, String name) {
}
