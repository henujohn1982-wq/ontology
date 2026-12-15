package com.item.platform.agent;

import com.item.platform.agent.model.ToolContext;
import com.item.platform.chat.AgentExecutionResult;
import com.item.platform.common.llm.model.AgentMessage;
import com.item.platform.common.llm.model.ChatMessage;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import org.bsc.langgraph4j.state.AgentState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** All data required to resume an Agent graph execution. */
public final class AgentGraphState extends AgentState {

    public static final String RUN_ID = "runId";
    public static final String AGENT_CODE = "agentCode";
    public static final String DATASET_CODE = "datasetCode";
    public static final String HISTORY = "history";
    public static final String SKILL_WORKSPACES = "skillWorkSpaces";
    public static final String MESSAGES = "messages";
    public static final String SYSTEM_PROMPT = "systemPrompt";
    public static final String SELECTED_SKILL_NAMES = "selectedSkillNames";
    public static final String SELECTED_TOOL_NAMES = "selectedToolNames";
    public static final String TOOL_ROUNDS = "toolRounds";
    public static final String TOOL_CALLS = "toolCalls";
    public static final String TOOL_FAILURES = "toolFailures";
    public static final String PENDING_TOOL_CALLS = "pendingToolCalls";
    public static final String STATUS = "status";
    public static final String CONTENT = "content";
    public static final String FAILURE_REASON = "failureReason";
    public static final String APPROVAL_DECISION = "approvalDecision";
    /** 表单提交恢复标志，由 GraphInput.resume 写入，而不是通过普通聊天消息传递。 */
    public static final String FORM_SUBMISSION = "formSubmission";
    /** 表单提交时使用的结构化 Tool 上下文及用户最终参数。 */
    public static final String FORM_TOOL_CALLS = "formToolCalls";
    /** Server-owned W3C context; kept out of client execution metadata. */
    public static final String TRACE_CONTEXT = "_otelTraceContext";

    public AgentGraphState(Map<String, Object> data) {
        super(new LinkedHashMap<>(data));
    }

    public static AgentGraphState initial(String runId, String agentCode) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(RUN_ID, runId);
        data.put(AGENT_CODE, agentCode);
        data.put(TOOL_ROUNDS, 0);
        data.put(MESSAGES, new ArrayList<>());
        data.put(TOOL_CALLS, new ArrayList<>());
        data.put(PENDING_TOOL_CALLS, new ArrayList<>());
        data.put(SELECTED_SKILL_NAMES, new ArrayList<>());
        data.put(SELECTED_TOOL_NAMES, new ArrayList<>());
        data.put(FORM_SUBMISSION, false);
        data.put(FORM_TOOL_CALLS, new ArrayList<>());
        return new AgentGraphState(data);
    }

    public static AgentGraphState initial(String runId, String agentCode, List<ChatMessage> messages,
                                          ToolContext context) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(RUN_ID, runId);
        data.put(AGENT_CODE, agentCode);
        data.put(TOOL_ROUNDS, 0);
        data.put(MESSAGES, messages.stream().map(message -> messageMap(
                AgentMessage.text(message.role(), message.content()))).toList());
        data.put(TOOL_CALLS, List.of());
        data.put(SELECTED_SKILL_NAMES, List.of());
        data.put(SELECTED_TOOL_NAMES, List.of());
        data.put(FORM_SUBMISSION, false);
        data.put(FORM_TOOL_CALLS, List.of());
        data.put(DATASET_CODE, context == null ? null : context.datasetCode());
        data.put(HISTORY, context == null ? List.of() : context.history().stream().map(AgentGraphState::chatMap).toList());
        data.put(SKILL_WORKSPACES, context == null ? Map.of() : new LinkedHashMap<>(context.skillWorkSpaces()));
        data.put("metadata", context == null ? Map.of() : new LinkedHashMap<>(context.metadata()));
        return new AgentGraphState(data);
    }

    public String runId() { return stringValue(RUN_ID); }
    public String agentCode() { return stringValue(AGENT_CODE); }
    public String status() { return stringValue(STATUS); }
    public String systemPrompt() { return stringValue(SYSTEM_PROMPT); }
    public String content() { return stringValue(CONTENT); }
    public String failureReason() { return stringValue(FAILURE_REASON); }
    public String approvalDecision() { return stringValue(APPROVAL_DECISION); }

    public int toolRounds() {
        Object value = value(TOOL_ROUNDS).orElse(0);
        return value instanceof Number number ? number.intValue() : Integer.parseInt(value.toString());
    }

    public List<AgentMessage> messages() {
        return maps(MESSAGES).stream().map(AgentGraphState::message).toList();
    }

    public List<String> selectedSkillNames() { return strings(SELECTED_SKILL_NAMES); }
    public List<String> selectedToolNames() { return strings(SELECTED_TOOL_NAMES); }

    public Map<String, Object> metadata() {
        Object raw = value("metadata").orElse(Map.of());
        if (!(raw instanceof Map<?, ?>)) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        ((Map<?, ?>) raw).forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    public boolean formSubmission() {
        return Boolean.TRUE.equals(value(FORM_SUBMISSION).orElse(false))
                || Boolean.TRUE.equals(metadata().get("formSubmission"));
    }

    /** 返回图状态中保存的结构化表单 Tool 上下文。 */
    public List<Map<String, Object>> formToolCalls() {
        Object raw = value(FORM_TOOL_CALLS).orElse(null);
        List<Map<String, Object>> persisted = mapsFrom(raw);
        if (!persisted.isEmpty()) return persisted;
        return mapsFrom(metadata().get("toolCalls"));
    }

    public List<AgentExecutionResult.ToolCallRecord> toolCalls() {
        return maps(TOOL_CALLS).stream().map(map -> new AgentExecutionResult.ToolCallRecord(
                text(map, "id"), text(map, "name"), text(map, "arguments"), text(map, "result"))).toList();
    }

    public List<String> toolFailures() {
        Object failures = value(TOOL_FAILURES).orElse(null);
        return failures instanceof List<?> list
                ? list.stream().filter(String.class::isInstance).map(String.class::cast).toList() : List.of();
    }

    public List<AgentExecutionResult.ToolCallRecord> pendingToolCalls() {
        return maps(PENDING_TOOL_CALLS).stream().map(map -> new AgentExecutionResult.ToolCallRecord(
                text(map, "id"), text(map, "name"), text(map, "arguments"), text(map, "result"))).toList();
    }

    public ToolContext toolContext() {
        List<ChatMessage> history = maps(HISTORY).stream()
                .map(map -> new ChatMessage(text(map, "role"), text(map, "content"))).toList();
        Map<String, String> workspaces = new LinkedHashMap<>();
        value(SKILL_WORKSPACES).ifPresent(raw -> {
            if (raw instanceof Map<?, ?> map) map.forEach((key, value) -> workspaces.put(String.valueOf(key), String.valueOf(value)));
        });
        return new ToolContext(stringValue(DATASET_CODE), history, workspaces, metadata());
    }

    public static Map<String, Object> messageMap(AgentMessage message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", message.role());
        map.put("content", message.content());
        map.put("toolCallId", message.toolCallId());
        map.put("name", message.name());
        map.put("toolCalls", message.toolCalls() == null ? List.of() : message.toolCalls().stream()
                .map(call -> Map.of("id", call.id(), "name", call.name(), "arguments", call.arguments())).toList());
        return map;
    }

    public static Map<String, Object> toolCallMap(AgentExecutionResult.ToolCallRecord call) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", call.id());
        map.put("name", call.name());
        map.put("arguments", call.arguments());
        map.put("result", call.result());
        return map;
    }

    private static Map<String, Object> chatMap(ChatMessage message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("role", message.role());
        map.put("content", message.content());
        return map;
    }

    private static AgentMessage message(Map<String, Object> map) {
        List<ToolExecutionRequest> calls = mapsFrom(map.get("toolCalls")).stream()
                .map(call -> ToolExecutionRequest.builder().id(text(call, "id")).name(text(call, "name"))
                        .arguments(text(call, "arguments")).build()).toList();
        return new AgentMessage(text(map, "role"), text(map, "content"), calls,
                text(map, "toolCallId"), text(map, "name"));
    }

    private List<Map<String, Object>> maps(String key) { return mapsFrom(value(key).orElse(List.of())); }
    private static List<Map<String, Object>> mapsFrom(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        return list.stream().filter(Map.class::isInstance).map(item -> {
            Map<String, Object> result = new LinkedHashMap<>();
            ((Map<?, ?>) item).forEach((key, value) -> result.put(String.valueOf(key), value));
            return result;
        }).toList();
    }
    private List<String> strings(String key) {
        Object raw = value(key).orElse(List.of());
        return raw instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }
    private static String text(Map<String, Object> map, String key) {
        Object value = map.get(key); return value == null ? null : value.toString();
    }
    private String stringValue(String key) { return value(key).map(Object::toString).orElse(null); }
}
