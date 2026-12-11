package com.item.platform.common.llm.model;

import dev.langchain4j.agent.tool.ToolExecutionRequest;

import java.util.List;

/** Tool Calling 循环内部使用的消息。 */
public record AgentMessage(
        String role,
        String content,
        List<ToolExecutionRequest> toolCalls,
        String toolCallId,
        String name) {

    public static AgentMessage text(String role, String content) {
        return new AgentMessage(role, content, null, null, null);
    }

    public static AgentMessage assistantTools(List<ToolExecutionRequest> toolCalls) {
        return new AgentMessage("assistant", null, List.copyOf(toolCalls), null, null);
    }

    public static AgentMessage tool(String callId, String name, String content) {
        return new AgentMessage("tool", content, null, callId, name);
    }
}
