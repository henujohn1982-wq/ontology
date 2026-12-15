package com.item.platform.chat;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

/**
 * 通用聊天请求，适用于 Console、企微以及未来其他渠道。
 */
public record ConversationChatRequest(
        @NotBlank(message = "conversationId 不能为空") String conversationId,
        String channel,
        String userId,
        @NotBlank(message = "message 不能为空") String message,
        String agentCode,
        String workspace,
        Map<String, Object> metadata) {
}
