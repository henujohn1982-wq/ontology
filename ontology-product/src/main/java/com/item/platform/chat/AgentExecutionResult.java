package com.item.platform.chat;

import java.util.List;
import java.util.Map;

/** Structured outcome of one Agent execution, including workflow state for future nodes. */
public record AgentExecutionResult(
        Status status,
        String content,
        List<ToolCallRecord> toolCalls,
        String nextNode,
        Map<String, Object> metadata) {

    public AgentExecutionResult {
        status = status == null ? Status.FAILED : status;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public boolean completed() {
        return status == Status.COMPLETED;
    }

    public boolean needsRouting() {
        return status == Status.NO_ANSWER || status == Status.FAILED;
    }

    public static AgentExecutionResult completed(String content, List<ToolCallRecord> toolCalls,
                                                 Map<String, Object> metadata) {
        return new AgentExecutionResult(Status.COMPLETED, content, toolCalls, null, metadata);
    }

    public static AgentExecutionResult noAnswer(List<ToolCallRecord> toolCalls, Map<String, Object> metadata) {
        return new AgentExecutionResult(Status.NO_ANSWER, null, toolCalls, "agent_route", metadata);
    }

    public static AgentExecutionResult failed(String reason, List<ToolCallRecord> toolCalls,
                                               Map<String, Object> metadata) {
        return new AgentExecutionResult(Status.FAILED, reason, toolCalls, "agent_route", metadata);
    }

    public enum Status {
        COMPLETED,
        NO_CAPABILITY,
        NO_ANSWER,
        FAILED,
        FORM_REQUEST,
        WAITING_HUMAN_CONFIRMATION
    }

    public record ToolCallRecord(String id, String name, String arguments, String result) {
    }
}
