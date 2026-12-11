package com.item.platform.common.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.*;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Captures final model messages and gateway IDs, never credentials, general HTTP headers or model output. */
public final class LlmInvocationTracing {
    private static final ObjectMapper JSON = new ObjectMapper();
    private LlmInvocationTracing() { }

    public static <T> T invoke(List<ChatMessage> messages, Supplier<T> invocation) {
        Span span = GlobalOpenTelemetry.getTracer("com.item.platform.nlp.llm")
                .spanBuilder("llm.generate").startSpan();
        span.setAttribute("langfuse.observation.type", "generation");
        if (span.isRecording()) {
            try {
                Snapshot snapshot = new Snapshot();
                String input = snapshot.capture(messages);
                span.setAttribute("langfuse.observation.input", input);
                span.setAttribute("langfuse.observation.metadata.inputTruncated", snapshot.truncated);
            } catch (RuntimeException | JsonProcessingException ignored) {
                // Telemetry must never prevent the original request from reaching the model.
                span.setAttribute("langfuse.observation.metadata.inputCaptureFailed", true);
            }
        }
        try (Scope ignored = ModelTrackIds.modelScope(span)) {
            return invocation.get();
        } catch (RuntimeException | Error failure) {
            span.setStatus(StatusCode.ERROR);
            span.setAttribute("error.type", failure.getClass().getName());
            throw failure;
        } finally {
            span.end();
        }
    }

    /** Fixed-depth projection: no arbitrary-object serialization or recursive argument parsing. */
    private static final class Snapshot {
        private int remaining = 8192;
        private boolean truncated;

        private String text(String value) {
            if (value == null) return null;
            int length = Math.min(value.length(), Math.min(4096, remaining));
            if (length < value.length()) truncated = true;
            remaining -= length;
            return value.substring(0, length);
        }

        private String capture(List<ChatMessage> source) throws JsonProcessingException {
            List<Map<String, Object>> messages = new ArrayList<>();
            for (ChatMessage message : source) {
                if (messages.size() == 32 || remaining == 0) { truncated = true; break; }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("role", message.type().name().toLowerCase(java.util.Locale.ROOT));
                if (message instanceof SystemMessage system) item.put("content", text(system.text()));
                if (message instanceof UserMessage user) item.put("content", text(user.singleText()));
                if (message instanceof AiMessage ai) {
                    item.put("role", "assistant");
                    if (ai.text() != null) item.put("content", text(ai.text()));
                    if (ai.hasToolExecutionRequests()) {
                        List<Map<String, Object>> calls = new ArrayList<>();
                        for (var call : ai.toolExecutionRequests()) {
                            if (calls.size() == 16 || remaining == 0) { truncated = true; break; }
                            Map<String, Object> function = new LinkedHashMap<>();
                            function.put("name", text(call.name()));
                            function.put("arguments", text(call.arguments()));
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("id", text(call.id()));
                            entry.put("type", "function");
                            entry.put("function", function);
                            calls.add(entry);
                        }
                        item.put("tool_calls", calls);
                    }
                }
                if (message instanceof ToolExecutionResultMessage tool) {
                    item.put("role", "tool");
                    item.put("tool_call_id", text(tool.id()));
                    item.put("name", text(tool.toolName()));
                    item.put("content", text(tool.text()));
                }
                messages.add(item);
            }
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("messages", messages);
            input.put("truncated", truncated);
            String encoded = JSON.writeValueAsString(input);
            // JSON escaping can expand text sixfold. Keep valid JSON under a hard total limit.
            while (encoded.length() > 32768 && !messages.isEmpty()) {
                messages.removeLast();
                truncated = true;
                input.put("truncated", true);
                encoded = JSON.writeValueAsString(input);
            }
            return encoded;
        }
    }
}
