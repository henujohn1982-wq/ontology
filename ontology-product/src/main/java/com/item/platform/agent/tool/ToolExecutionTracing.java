package com.item.platform.agent.tool;


import com.item.platform.agent.model.AgentDefinition;
import com.item.platform.agent.model.ToolContext;
import com.item.platform.agent.model.ToolRegistration;
import com.item.platform.agent.service.ToolExecutionContextHolder;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;

import java.util.function.Supplier;

/** API-only execution boundary; the Java Agent owns the SDK and export lifecycle. */
public final class ToolExecutionTracing {
    private ToolExecutionTracing() { }

    /** Shared Graph boundary, including resumed calls; metadata comes from trusted runtime definitions. */
    public static String execute(ToolExecutionRequest call, ToolRegistration handler, AgentDefinition agent,
                                 java.util.List<String> selectedSkills, ToolContext context) {
        var owners = agent.skills().stream()
                .filter(skill -> selectedSkills.contains(skill.skillCode()) && skill.toolCodes().contains(call.name()))
                .map(AgentDefinition.RuntimeSkill::skillCode).distinct().limit(2).toList();
        String skillCode = owners.size() == 1 ? owners.getFirst() : null;
        ToolExecutionContextHolder.set(context);
        try {
            return execute(call, handler.displayName(), agent.agentId(), skillCode,
                    () -> handler.executor().execute(call, agent.agentId()));
        } finally {
            ToolExecutionContextHolder.clear();
        }
    }

    public static String execute(ToolExecutionRequest call, String agentCode, String skillCode,
                                 Supplier<String> execution) {
        return execute(call, null, agentCode, skillCode, execution);
    }

    public static String execute(ToolExecutionRequest call, String displayName, String agentCode, String skillCode,
                                 Supplier<String> execution) {
        String name = displayName == null || displayName.isBlank() ? call.name() : displayName;
        Span span = GlobalOpenTelemetry.getTracer("com.item.platform.nlp.tools")
                .spanBuilder(bounded(name)).startSpan();
        span.setAttribute("langfuse.observation.type", "tool");
        attribute(span, "toolCode", call.name());
        attribute(span, "toolName", name);
        attribute(span, "displayName", name);
        attribute(span, "callId", call.id());
        attribute(span, "agentCode", agentCode);
        attribute(span, "skillCode", skillCode);
        try (Scope ignored = span.makeCurrent()) {
            String result = execution.get();
            span.setStatus(StatusCode.OK);
            return result;
        } catch (RuntimeException | Error failure) {
            span.setStatus(StatusCode.ERROR);
            span.setAttribute("error.type", bounded(failure.getClass().getName()));
            span.setAttribute("langfuse.observation.level", "ERROR");
            throw failure;
        } finally {
            span.end();
        }
    }

    private static void attribute(Span span, String key, String value) {
        if (value != null) span.setAttribute("langfuse.observation.metadata." + key, bounded(value));
    }

    private static String bounded(String value) {
        return value == null ? "tool" : value.substring(0, Math.min(value.length(), 256));
    }
}
