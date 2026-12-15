package com.item.platform.agent.graph;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.util.LinkedHashMap;
import java.util.Map;

/** W3C span context only: safe to serialize in a server-owned graph checkpoint. */
public final class GraphTraceContext {
    private static final W3CTraceContextPropagator PROPAGATOR = W3CTraceContextPropagator.getInstance();
    private static final TextMapGetter<Map<String, String>> GETTER = new TextMapGetter<>() {
        @Override public Iterable<String> keys(Map<String, String> carrier) { return carrier.keySet(); }
        @Override public String get(Map<String, String> carrier, String key) { return carrier.get(key); }
    };

    private GraphTraceContext() { }

    public static Map<String, String> capture() {
        return capture(Context.current());
    }

    public static Map<String, String> capture(Context context) {
        Map<String, String> carrier = new LinkedHashMap<>();
        PROPAGATOR.inject(context, carrier, Map::put);
        return Map.copyOf(carrier);
    }

    public static Context restore(Object saved, Context fallback) {
        if (!(saved instanceof Map<?, ?> values)) return fallback;
        Map<String, String> carrier = new LinkedHashMap<>();
        for (String key : new String[] {"traceparent", "tracestate"}) {
            Object value = values.get(key);
            if (value instanceof String text && text.length() <= 512) carrier.put(key, text);
        }
        Context restored = PROPAGATOR.extract(Context.root(), carrier, GETTER);
        return Span.fromContext(restored).getSpanContext().isValid() ? restored : fallback;
    }
}
