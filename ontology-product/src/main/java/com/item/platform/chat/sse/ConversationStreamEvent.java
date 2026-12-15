package com.item.platform.chat.sse;

import com.item.platform.chat.ConversationChatResponse;

import java.time.Instant;

/**
 * Event sent by the optional streaming chat endpoint.
 */
public record ConversationStreamEvent(
        String type,
        String message,
        ConversationChatResponse response,
        Instant timestamp) {

    public static ConversationStreamEvent progress(String type, String message) {
        return new ConversationStreamEvent(type, message, null, Instant.now());
    }

    public static ConversationStreamEvent finalResponse(ConversationChatResponse response) {
        return new ConversationStreamEvent("final", response.content(), response, Instant.now());
    }

    public static ConversationStreamEvent error(String message) {
        return new ConversationStreamEvent("error", message, null, Instant.now());
    }

    public static ConversationStreamEvent done() {
        return progress("done", "处理完成");
    }
}
