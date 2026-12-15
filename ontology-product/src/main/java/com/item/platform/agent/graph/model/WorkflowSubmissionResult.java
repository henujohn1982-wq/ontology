package com.item.platform.agent.graph.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

/** A successful asynchronous workflow submission, recognized by protocol, not Tool name. */
public record WorkflowSubmissionResult(String workflowId, String workflowName, String status, String formTaskId) {
    public static final String METADATA = "workflowSubmission";

    public static WorkflowSubmissionResult extract(ObjectMapper mapper, String response) {
        if (response == null || response.isBlank()) return null;
        try {
            JsonNode node = mapper.readTree(response);
            for (int depth = 0; depth < 4 && node != null && node.isObject(); depth++) {
                if (node.has("success") && !node.path("success").asBoolean(false)) return null;
                if (node.has("code") && !java.util.Set.of("0", "200").contains(node.path("code").asText())) return null;
                if (node.path("success").isBoolean() && node.path("success").asBoolean()
                        && node.path("workflowId").isTextual() && !node.path("workflowId").asText().isBlank()
                        && "RUNNING".equals(node.path("status").asText())) {
                    return new WorkflowSubmissionResult(node.path("workflowId").asText(),
                            text(node, "workflowName"), "RUNNING", text(node, "formTaskId"));
                }
                node = node.get("data");
            }
        } catch (Exception ignored) {
            // Ordinary Tool text is not a workflow receipt.
        }
        return null;
    }

    public Map<String, Object> metadata() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("workflowId", workflowId);
        result.put("status", status);
        if (workflowName != null) result.put("workflowName", workflowName);
        if (formTaskId != null) result.put("formTaskId", formTaskId);
        return result;
    }

    private static String text(JsonNode node, String key) {
        return node.path(key).isTextual() ? node.path(key).asText() : null;
    }
}
