package com.item.platform.common.llm;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.context.Scope;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Actual AI Gateway request IDs, separate from inbound MDC IDs and OTel trace IDs. */
public final class ModelTrackIds {
    private static final ContextKey<Ids> TURN = ContextKey.named("nlp-model-track-ids-turn");
    private static final ContextKey<Ids> CALL = ContextKey.named("nlp-model-track-ids-call");
    private static final AttributeKey<List<String>> IDS =
            AttributeKey.stringArrayKey("langfuse.observation.metadata.trackIds");

    private ModelTrackIds() { }

    public static Turn openTurn() {
        return new Turn();
    }

    public static Scope modelScope(Span span) {
        return Context.current().with(span).with(CALL, new Ids(span)).makeCurrent();
    }

    /** Called where the outbound request header is generated, including retry attempts. */
    public static void record(String id) {
        Ids call = Context.current().get(CALL);
        if (call != null) call.add(id);
        else Span.current().setAttribute("langfuse.observation.metadata.trackId", id);
        Ids turn = Context.current().get(TURN);
        if (turn != null) turn.add(id);
    }

    public static String appendFooter(String content) {
        Ids ids = Context.current().get(TURN);
        return appendFooter(content, ids == null ? List.of() : ids.snapshot());
    }

    public static String appendFooter(String content, List<String> ids) {
        if (ids.isEmpty()) return content;
        String footer = "trackId：\n" + String.join("\n", ids);
        return (content == null || content.isBlank()) ? footer : content + "\n\n" + footer;
    }

    public static final class Turn implements AutoCloseable {
        private final Ids ids = new Ids(Span.current());
        private final Scope scope = Context.current().with(TURN, ids).makeCurrent();

        public List<String> ids() { return ids.snapshot(); }

        @Override
        public void close() { scope.close(); }
    }

    private static final class Ids {
        private final LinkedHashSet<String> values = new LinkedHashSet<>();
        private final Span span;

        private Ids(Span span) { this.span = span; }

        private synchronized void add(String id) {
            values.add(id);
            span.setAttribute("langfuse.observation.metadata.trackId", id);
            span.setAttribute(IDS, new ArrayList<>(values));
        }

        private synchronized List<String> snapshot() { return List.copyOf(values); }
    }
}
