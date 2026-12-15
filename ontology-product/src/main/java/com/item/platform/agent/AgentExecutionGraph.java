package com.item.platform.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.item.platform.agent.graph.GraphObservationTracing;
import com.item.platform.agent.graph.GraphTraceContext;
import com.item.platform.agent.graph.model.WorkflowSubmissionResult;
import com.item.platform.agent.model.AgentDefinition;
import com.item.platform.agent.model.ToolContext;
import com.item.platform.agent.service.SkillDiscoveryService;
import com.item.platform.agent.tool.AgentToolRegistration;
import com.item.platform.agent.tool.ToolExecutionTracing;
import com.item.platform.chat.AgentExecutionResult;
import com.item.platform.chat.listener.AgentProgressListener;
import com.item.platform.common.llm.ToolCallingLlmClient;
import com.item.platform.common.llm.model.AgentMessage;
import com.item.platform.common.llm.model.ChatMessage;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.RunnableConfig;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
public class AgentExecutionGraph {
    private static final int MAX_TOOL_ROUNDS = 3;
    private  ToolCallingLlmClient llmClient;
    private SkillDiscoveryService skillDiscoveryService;
    private  AgentRegistry agentRegistry;
    private  ObjectMapper objectMapper = new ObjectMapper();
    private  AgentResultRenderer resultRenderer = new AgentResultRenderer(objectMapper);
    private final ThreadLocal<AgentDefinition> compatibilityDefinition = new ThreadLocal<>();
    private final ThreadLocal<AgentProgressListener> progress = new ThreadLocal<>();
    private CompiledGraph<AgentGraphState> graph;
    private CompletableFuture<Map<String, Object>> executeTools(AgentGraphState state) {
        AgentDefinition agent = agent(state);
        ToolContext context = state.toolContext();
        Map<String, Object> executionMetadata = new LinkedHashMap<>(context.metadata());
        if (state.formSubmission()) executionMetadata.put("confirmedToolCalls", state.formToolCalls());
        context = new ToolContext(context.datasetCode(), context.history(), context.skillWorkSpaces(), executionMetadata);
        Map<String, AgentToolRegistration> tools = tools(agent, state.selectedToolNames());
        List<AgentExecutionResult.ToolCallRecord> records = new ArrayList<>(state.toolCalls());
        List<Map<String, Object>> messages = new ArrayList<>();
        state.messages().forEach(message -> messages.add(AgentGraphState.messageMap(message)));
        List<ToolExecutionRequest> calls = state.messages().get(state.messages().size() - 1).toolCalls();
        boolean canKeepPartialResults = state.formSubmission() && calls.size() > 1 && calls.stream().allMatch(call ->
                java.util.Set.of("item-platform_getCostMetric_post", "item-platform_getServiceAvailabilityMetric_post",
                        "item-platform_getStatusCodeMetric_post", "item-platform_getTrafficStats_post",
                        "item-platform_appCodeChart_post", "item-platform_tenantChart_post",
                        "item-platform_totalChart_post").contains(call.name()));
        List<String> failures = new ArrayList<>();
        try {
            for (ToolExecutionRequest call : calls) {
                AgentToolRegistration handler = tools.get(call.name());
                if (handler == null) return fail("模型调用了当前 Agent 未授权的 Tool: " + call.name());
                log.info("Agent Graph tool start, agentCode={}, toolName={}, securityType={}, argumentChars={}",
                        state.agentCode(), call.name(), handler.securityType(),
                        call.arguments() == null ? 0 : call.arguments().length());
                progress().onProgress("tool_start", "正在调用Tool：" + call.name());
                String result;
                try {
                    result = ToolExecutionTracing.execute(call, handler, agent, state.selectedSkillNames(), context);
                } catch (Exception exception) {
                    if (!canKeepPartialResults) throw exception;
                    log.warn("Statistics tool failed in batch: {}", call.name(), exception);
                    String failure = StringUtils.hasText(exception.getMessage()) ? exception.getMessage() : "查询失败";
                    failures.add("- " + chartTitle(handler) + "：" + failure);
                    messages.add(AgentGraphState.messageMap(AgentMessage.tool(call.id(), call.name(), "查询失败：" + failure)));
                    continue;
                }
                progress().onProgress("tool_complete", "Tool调用完成：" + call.name());
                log.info("Agent Graph tool finish, agentCode={}, toolName={}, resultChars={}",
                        state.agentCode(), call.name(), result == null ? 0 : result.length());
                AgentMessage toolMessage = AgentMessage.tool(call.id(), call.name(), result);
                messages.add(AgentGraphState.messageMap(toolMessage));
                records.add(new AgentExecutionResult.ToolCallRecord(call.id(), call.name(), call.arguments(), result));
            }
            if (failures.size() == calls.size()) return fail("查询失败\n\n" + String.join("\n", failures));
            return completed(Map.of(AgentGraphState.MESSAGES, messages, AgentGraphState.TOOL_FAILURES, failures,
                    AgentGraphState.TOOL_CALLS,
                    records.stream().map(AgentGraphState::toolCallMap).toList(), AgentGraphState.TOOL_ROUNDS, state.toolRounds() + 1));
        } catch (Exception exception) {
            log.warn("LangGraph Tool execution failed, agentCode={}, reason={}", state.agentCode(), exception.getMessage(), exception);
            return fail(exception.getMessage());
        }
    }
    private AgentExecutionResult executeGraph(AgentDefinition agent, List<ChatMessage> messages,
                                              ToolContext context, AgentProgressListener listener,
                                              boolean approvalGranted, String threadId) {
        GraphObservationTracing.selection(agent, null);
        String runId = StringUtils.hasText(threadId) ? threadId : UUID.randomUUID().toString();
        progress.set(listener == null ? AgentProgressListener.NOOP : listener);
        if (agentRegistry == null) compatibilityDefinition.set(agent);
        try {
            log.info("Agent Graph start, runId={}, agentCode={}, messageCount={}, approvalGranted={}",
                    runId, agent.agentId(), messages == null ? 0 : messages.size(), approvalGranted);
            AgentGraphState initial = AgentGraphState.initial(runId, agent.agentId(), messages,
                    context == null ? new ToolContext(null, List.of(), agent.skillWorkSpaces()) : context);
            Map<String, Object> tracedData = new LinkedHashMap<>(initial.data());
            tracedData.put(AgentGraphState.TRACE_CONTEXT, GraphTraceContext.capture());
            initial = new AgentGraphState(tracedData);
            if (approvalGranted) {
                Map<String, Object> approvedData = new LinkedHashMap<>(initial.data());
                approvedData.put(AgentGraphState.APPROVAL_DECISION, "confirm");
                initial = new AgentGraphState(approvedData);
            }
            AgentGraphState result = graph.invoke(initial.data(), RunnableConfig.builder()
                            .threadId(runId)
                            .build())
                    .orElseThrow(() -> new IllegalStateException("Agent graph returned no final state"));
            AgentExecutionResult executionResult = result(result);
            log.info("Agent Graph finish, runId={}, agentCode={}, status={}, toolCallCount={}",
                    runId, agent.agentId(), executionResult.status(), executionResult.toolCalls().size());
            if (executionResult.status() == AgentExecutionResult.Status.WAITING_HUMAN_CONFIRMATION) {
                log.info("Agent Graph approval checkpoint created, runId={}, threadHash={}, pendingToolCount={}",
                        runId, Integer.toHexString(runId.hashCode()), executionResult.toolCalls().size());
            }
            return executionResult;
        } finally {
            progress.remove();
            compatibilityDefinition.remove();
        }
    }
    private AgentExecutionResult result(AgentGraphState state) {
        AgentExecutionResult.Status status = AgentExecutionResult.Status.valueOf(state.status());
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("agentId", state.agentCode());
        metadata.put("rounds", state.toolRounds());
        metadata.put("graphThreadId", state.runId());
        metadata.put("toolCalls", state.formToolCalls());
        Object submission = state.data().get(WorkflowSubmissionResult.METADATA);
        if (submission instanceof Map<?, ?>) metadata.put(WorkflowSubmissionResult.METADATA, submission);
        Object formExecutionMetadata = state.data().get("formExecutionMetadata");
        if (formExecutionMetadata instanceof Map<?, ?> map) {
            map.forEach((key, value) -> metadata.put(String.valueOf(key), value));
        }
        return switch (status) {
            case COMPLETED -> AgentExecutionResult.completed(state.content(), state.toolCalls(), metadata);
            case NO_CAPABILITY -> new AgentExecutionResult(status, null, state.toolCalls(), "agent_route", metadata);
            case NO_ANSWER -> AgentExecutionResult.noAnswer(state.toolCalls(), metadata);
            case WAITING_HUMAN_CONFIRMATION -> new AgentExecutionResult(status, "等待人工确认后继续执行工具",
                    state.pendingToolCalls(), "await_tool_approval", metadata);
            case FORM_REQUEST -> {
                Map<String, Object> formMetadata = new LinkedHashMap<>(metadata);
                formMetadata.put("formSchema", state.data().get("formSchema"));
                yield new AgentExecutionResult(status, "完善并确认以下信息：",
                        state.pendingToolCalls(), null, formMetadata);
            }
            default -> AgentExecutionResult.failed(state.failureReason(), state.toolCalls(), metadata);
        };
    }
    private AgentDefinition agent(AgentGraphState state) {
        if (agentRegistry != null) {
            AgentDefinition definition = agentRegistry.get(state.agentCode()).orElseThrow(() ->
                    new IllegalStateException("Agent definition not found: " + state.agentCode()));
            traceSelection(definition, state);
            return definition;
        }
        AgentDefinition compatibility = compatibilityDefinition.get();
        if (compatibility != null && compatibility.agentId().equals(state.agentCode())) {
            traceSelection(compatibility, state);
            return compatibility;
        }
        throw new IllegalStateException("Agent registry is required to resolve: " + state.agentCode());
    }
    private Map<String, AgentToolRegistration> tools(AgentDefinition agent, List<String> names) {
        Map<String, AgentToolRegistration> result = new LinkedHashMap<>();
        names.forEach(name -> Optional.ofNullable(agent.tools().get(name)).ifPresent(tool -> result.put(name, tool)));
        return result;
    }
    private static CompletableFuture<Map<String, Object>> completed(Map<String, Object> update) {
        return CompletableFuture.completedFuture(update);
    }
    private CompletableFuture<Map<String, Object>> fail(String reason) {
        return completed(Map.of(AgentGraphState.STATUS, AgentExecutionResult.Status.FAILED.name(),
                AgentGraphState.FAILURE_REASON, reason == null ? "Agent execution failed" : reason));
    }
    private AgentProgressListener progress() {
        return progress.get() == null ? AgentProgressListener.NOOP : progress.get();
    }
    private void traceSelection(AgentDefinition definition, AgentGraphState state) {
        GraphObservationTracing.selection(definition, state.selectedSkillNames().isEmpty() ? null : definition.skills().stream()
                                                                                                    .filter(skill -> state.selectedSkillNames().contains(skill.skillCode())).toList());
    }
    private String chartTitle(AgentToolRegistration registration) {
        Object title = registration.formSchema().get("title");
        if (title != null && StringUtils.hasText(title.toString())) return title.toString();
        String description = registration.specification().description();
        return StringUtils.hasText(description) ? description : registration.specification().name();
    }
}
