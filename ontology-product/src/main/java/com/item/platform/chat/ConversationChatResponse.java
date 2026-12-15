package com.item.platform.chat;

import java.time.Instant;
import java.util.Map;

/**
 * 通用聊天响应。
 */
public record ConversationChatResponse(
        boolean success,
        String channel,
        String conversationId,
        String conversationKey,
        String replyType,
        String route,
        String content,
        String selectedAgentCode,
        String selectedWorkspace,
        String suggestedWorkspace,
        String suggestionReason,
        String originalQuestion,
        boolean historyCleared,
        String errorMessage,
        String graphThreadId,
        Instant timestamp,
        Object formSchema,
        Map<String, Object> executionMetadata) {

    @com.fasterxml.jackson.annotation.JsonProperty("workflowSubmission")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public Object workflowSubmission() {
        return executionMetadata == null ? null : executionMetadata.get("workflowSubmission");
    }

    public ConversationChatResponse withWorkflowSubmission(AgentExecutionResult result) {
        Object submission = result.metadata().get("workflowSubmission");
        if (!(submission instanceof Map<?, ?>)) return this;
        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        if (executionMetadata != null) metadata.putAll(executionMetadata);
        metadata.put("workflowSubmission", submission);
        return new ConversationChatResponse(success, channel, conversationId, conversationKey,
                replyType, route, content, selectedAgentCode, selectedWorkspace,
                suggestedWorkspace, suggestionReason, originalQuestion, historyCleared,
                errorMessage, graphThreadId, timestamp, formSchema, metadata);
    }

    /** Capture while the graph span is still current, before returning to transport code. */
    public ConversationChatResponse withTraceId() {
        String traceId = ReplyTraceId.current();
        if (traceId == null || executionMetadata != null && executionMetadata.containsKey("traceId")) return this;
        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        if (executionMetadata != null) metadata.putAll(executionMetadata);
        metadata.put("traceId", traceId);
        return new ConversationChatResponse(success, channel, conversationId, conversationKey,
                replyType, route, content, selectedAgentCode, selectedWorkspace,
                suggestedWorkspace, suggestionReason, originalQuestion, historyCleared,
                errorMessage, graphThreadId, timestamp, formSchema, metadata);
    }

    /** Attach gateway IDs to the transport response, never to model prompt/history. */
    public ConversationChatResponse withModelTrackIds(java.util.List<String> ids) {

        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        if (executionMetadata != null) metadata.putAll(executionMetadata);
        metadata.put("trackIds", java.util.List.copyOf(ids));
        String traceId = ReplyTraceId.current();
        if (traceId != null) metadata.putIfAbsent("traceId", traceId);
        return new ConversationChatResponse(success, channel, conversationId, conversationKey,
                replyType, route, content, selectedAgentCode, selectedWorkspace,
                suggestedWorkspace, suggestionReason, originalQuestion, historyCleared,
                errorMessage, graphThreadId, timestamp, formSchema, metadata);
    }

    public static ConversationChatResponse answer(
            String channel,
            String conversationId,
            String conversationKey,
            String route,
            String content,
            String selectedAgentCode,
            String selectedWorkspace) {
        return new ConversationChatResponse(true, channel, conversationId, conversationKey,
                "text", route, content, selectedAgentCode, selectedWorkspace,
                null, null, null, false, null, null, Instant.now(), null, null);
    }

    public static ConversationChatResponse command(
            String channel,
            String conversationId,
            String conversationKey,
            String route,
            String content,
            String selectedAgentCode,
            String selectedWorkspace,
            boolean historyCleared) {
        return new ConversationChatResponse(true, channel, conversationId, conversationKey,
                "command", route, content, selectedAgentCode, selectedWorkspace,
                null, null, null, historyCleared, null, null, Instant.now(), null, null);
    }

    public static ConversationChatResponse suggestion(
            String channel,
            String conversationId,
            String conversationKey,
            String content,
            String suggestedWorkspace,
            String suggestionReason,
            String originalQuestion) {
        return new ConversationChatResponse(true, channel, conversationId, conversationKey,
                "workspace_suggestion", "RECOMMENDATION", content,
                null, null, suggestedWorkspace, suggestionReason, originalQuestion,
                false, null, null, Instant.now(), null, null);
    }

    public static ConversationChatResponse selectionRequired(
            String channel,
            String conversationId,
            String conversationKey,
            String content) {
        return new ConversationChatResponse(true, channel, conversationId, conversationKey,
                "text", "SELECTION_REQUIRED", content,
                null, null, null, null, null, false, null, null, Instant.now(), null, null);
    }

    public static ConversationChatResponse toolApproval(
            String channel, String conversationId, String conversationKey, String content,
            String agentCode, String graphThreadId) {
        return new ConversationChatResponse(true, channel, conversationId, conversationKey,
                "tool_approval", "TOOL_APPROVAL_REQUIRED", content,
                agentCode, null, null, null, null, false, null, graphThreadId, Instant.now(), null, null);
    }

    public static ConversationChatResponse formRequest(
            String channel, String conversationId, String conversationKey, String content,
            String agentCode, Object formSchema, Map<String, Object> executionMetadata) {
        return new ConversationChatResponse(true, channel, conversationId, conversationKey,
                "form_request", "TOOL_FORM_REQUIRED", content,
                agentCode, null, null, null, null, false, null, null, Instant.now(), formSchema,
                executionMetadata);
    }

    public static ConversationChatResponse failure(
            String channel,
            String conversationId,
            String conversationKey,
            String errorMessage) {
        return new ConversationChatResponse(false, channel, conversationId, conversationKey,
                "error", "ERROR", null,
                null, null, null, null, null, false, errorMessage, null, Instant.now(), null, null);
    }
}
