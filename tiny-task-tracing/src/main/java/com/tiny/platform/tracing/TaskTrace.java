package com.tiny.platform.tracing;

import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.util.HashMap;
import java.util.List;

/** Persists only W3C traceparent. A durable execution starts a new trace with a link to its origin. */
public final class TaskTrace {
    private static final W3CTraceContextPropagator W3C = W3CTraceContextPropagator.getInstance();
    private static final String TRACEPARENT = "traceparent";
    private static final TextMapGetter<String> TRACEPARENT_GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(String carrier) {
            return List.of(TRACEPARENT);
        }

        @Override
        public String get(String carrier, String key) {
            return TRACEPARENT.equals(key) ? carrier : null;
        }
    };

    private TaskTrace() {}

    public static String capture(Tracer tracer) {
        Span span = tracer == null ? null : tracer.currentSpan();
        if (span == null) return null;

        var current = span.context();
        var flags = Boolean.TRUE.equals(current.sampled()) ? TraceFlags.getSampled() : TraceFlags.getDefault();
        var origin = SpanContext.create(current.traceId(), current.spanId(), flags, TraceState.getDefault());
        var carrier = new HashMap<String, String>();
        W3C.inject(Context.root().with(io.opentelemetry.api.trace.Span.wrap(origin)), carrier, HashMap::put);
        return carrier.get(TRACEPARENT);
    }

    public static Span.Builder execution(Tracer tracer, String traceparent) {
        var builder = tracer.spanBuilder().setNoParent();
        var origin = io.opentelemetry.api.trace.Span.fromContext(
                W3C.extract(Context.root(), traceparent, TRACEPARENT_GETTER)).getSpanContext();
        if (origin.isValid()) {
            var linkedContext = tracer.traceContextBuilder()
                    .traceId(origin.getTraceId())
                    .spanId(origin.getSpanId())
                    .sampled(origin.isSampled())
                    .build();
            builder.addLink(new Link(linkedContext));
        }
        return builder;
    }
}
