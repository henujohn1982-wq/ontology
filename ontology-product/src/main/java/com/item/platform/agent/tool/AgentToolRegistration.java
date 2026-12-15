package com.item.platform.agent.tool;

import com.item.platform.agent.model.ToolContext;
import com.item.platform.agent.model.ToolDefinition;
import com.item.platform.agent.service.ToolExecutionContextHolder;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.ToolExecutor;

import java.util.Map;

/**
 * 继承langchain4j的ToolRegistration，扩展属性
 */
public interface AgentToolRegistration {
    /** Trusted short display label, never the model-facing description. Null means use the tool code. */
    default String displayName() { return null; }

    /** Runtime policy loaded from Console; unknown or missing values are read-only. */
    default String securityType() { return "READ_ONLY"; }

    /** Protected invocation inputs must not be captured in observability payloads. */
    default boolean requiresExecutionContext() { return false; }

    default boolean requiresApproval() { return "REQUIRES_APPROVAL".equalsIgnoreCase(securityType()); }

    /** Optional form definition derived from the same runtime Tool schema. */
    default Map<String, Object> formSchema() { return Map.of(); }

    default ToolSpecification specification() {
        ToolDefinition legacy = definition();
        JsonObjectSchema schema = JsonObjectSchema.builder()
                .properties(Map.of())
                .build();
        return ToolSpecification.builder()
                .name(legacy.name())
                .description(legacy.description())
                .parameters(schema)
                .build();
    }

    default ToolExecutor executor() {
        return (request, memoryId) -> execute(request.arguments(), ToolExecutionContextHolder.current());
    }

    /** @deprecated migrate to {@link #specification()} */
    @Deprecated
    default ToolDefinition definition() {
        throw new UnsupportedOperationException("工具必须提供 LangChain4j ToolSpecification");
    }

    /** @deprecated migrate to {@link #executor()} */
    @Deprecated
    default String execute(String arguments, ToolContext context) {
        throw new UnsupportedOperationException("工具必须提供 LangChain4j ToolExecutor");
    }
}
