package com.item.platform.agent.model;

import java.util.Map;

/** 提供给模型的函数工具定义。 */
public record ToolDefinition(
        String name,
        String description,
        Map<String, Object> parameters
) {
}
