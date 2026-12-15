package com.item.platform.chat;

import io.opentelemetry.api.trace.Span;

/** The actual OTel trace identifier used to look up a complete conversation task. */
public final class ReplyTraceId {
    private ReplyTraceId() { }

    public static String current() {
        var context = Span.current().getSpanContext();
        return context.isValid() ? context.getTraceId() : null;
    }
}
