package com.item.platform.common.llm;

import com.item.platform.common.llm.model.ChatMessage;

import java.util.List;

/**
 * 定义模型对话能力，隔离具体 HTTP 协议实现。
 */
public interface LlmClient {

    /** 使用指定 Skill SOP 生成回答。 */
    String chat(String skillPrompt, List<ChatMessage> messages);

    /** 基于默认系统提示生成回答。 */
    default String chat(List<ChatMessage> messages) {
        return chat(null, messages);
    }
}
