package com.item.platform.chat;

import jakarta.validation.constraints.NotBlank;

/**
 * 通用会话重置请求。
 */
public record ConversationResetRequest(
        @NotBlank(message = "conversationId 不能为空") String conversationId,
        String channel) {
}
