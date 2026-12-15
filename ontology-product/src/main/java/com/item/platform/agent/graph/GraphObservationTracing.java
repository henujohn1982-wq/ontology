package com.item.platform.agent.graph;

import com.item.platform.agent.model.AgentDefinition;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.context.Scope;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Synchronous graph invocation boundaries only; the Java Agent owns SDK/export. */
public final class GraphObservationTracing {
    public enum Type { AGENT, CHAIN }
    private static final ContextKey<Span> GRAPH_SPAN = ContextKey.named("nlp.graph.observation");

    private GraphObservationTracing() { }

    public static <T> T execute(String name, Type type, Supplier<T> invocation, Predicate<T> failed) {
        return execute(name, type, Context.current(), invocation, failed);
    }

    public static <T> T execute(String name, Type type, Context parent,
                                Supplier<T> invocation, Predicate<T> failed) {
        Span span = GlobalOpenTelemetry.getTracer("com.item.platform.nlp.graph")
                .spanBuilder(name).setParent(parent).startSpan();
        span.setAttribute("langfuse.observation.type", type.name().toLowerCase(java.util.Locale.ROOT));
        try (Scope ignored = Context.current().with(span).with(GRAPH_SPAN, span).makeCurrent()) {
            T result = invocation.get();
            // Graphs may convert exceptions into business results before returning.
            if (failed.test(result)) {
                markFailed(span);
            } else {
                span.setStatus(StatusCode.OK);
            }
            return result;
        } catch (RuntimeException | Error failure) {
            markFailed(span);
            span.setAttribute("error.type", failure.getClass().getName());
            throw failure;
        } finally {
            span.end();
        }
    }

    /** Annotate both the Agent boundary and the current discovery/phase span. */
    public static void selection(AgentDefinition agent, List<AgentDefinition.RuntimeSkill> skills) {
        Span graph = Context.current().get(GRAPH_SPAN);
        if (graph != null) selection(graph, agent, skills);
        Span current = Span.current();
        if (graph == null || !current.getSpanContext().equals(graph.getSpanContext())) {
            selection(current, agent, skills);
        }
    }

    private static void selection(Span span, AgentDefinition agent, List<AgentDefinition.RuntimeSkill> skills) {
        if (!span.isRecording()) return;
        span.setAttribute("langfuse.observation.metadata.agentCode", bounded(agent.agentId()));
        span.setAttribute("langfuse.observation.metadata.agentName",
                bounded(agent.displayName() == null || agent.displayName().isBlank() ? agent.agentId() : agent.displayName()));
        if (skills != null) {
            span.setAttribute(AttributeKey.stringArrayKey("langfuse.observation.metadata.skillCodes"),
                    skills.stream().limit(32).map(skill -> bounded(skill.skillCode())).toList());
            span.setAttribute(AttributeKey.stringArrayKey("langfuse.observation.metadata.skillNames"),
                    skills.stream().limit(32).map(skill -> bounded(skill.name() == null || skill.name().isBlank()
                            ? skill.skillCode() : skill.name())).toList());
        }
    }

    private static String bounded(String value) {
        return value == null ? "" : value.substring(0, Math.min(value.length(), 256));
    }

    private static void markFailed(Span span) {
        span.setStatus(StatusCode.ERROR);
        span.setAttribute("langfuse.observation.level", "ERROR");
    }
}
