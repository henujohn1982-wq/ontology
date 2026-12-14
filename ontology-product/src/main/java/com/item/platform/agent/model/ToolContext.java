package com.item.platform.agent.model;

import com.item.platform.common.llm.model.ChatMessage;

import java.util.List;
import java.util.Map;

/**
 * 工具执行时由系统注入的可信上下文。
 * @param datasetCode  数据集
 * @param history  历史消息
 * @param skillWorkSpaces
 * @param metadata
 */
public record ToolContext(
        String datasetCode,
        List<ChatMessage> history,
        Map<String, String> skillWorkSpaces,
        Map<String, Object> metadata) {
    public ToolContext {
        history = history == null ? List.of() : List.copyOf(history);
        skillWorkSpaces = skillWorkSpaces == null ? Map.of() : Map.copyOf(skillWorkSpaces);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public ToolContext(String datasetCode, List<ChatMessage> history, Map<String, String> skillWorkSpaces) {
        this(datasetCode, history, skillWorkSpaces, Map.of());
    }
}
