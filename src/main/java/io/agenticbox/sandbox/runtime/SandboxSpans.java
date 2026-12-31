package io.agenticbox.sandbox.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.sandbox.events.SandboxEvent;
import io.agenticbox.sandbox.events.SandboxEventError;
import io.agenticbox.sandbox.events.SandboxEventPhase;
import io.agenticbox.sandbox.events.SandboxEventSinks;
import io.agenticbox.sandbox.events.SandboxEvents;
import io.agenticbox.tracing.CreateSpanOptions;
import io.agenticbox.tracing.CreateSpans;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Trace;

import io.agenticbox.tracing.TraceOptions;
import io.agenticbox.tracing.Tracing;
import io.agenticbox.tracing.TracingContext;
import io.agenticbox.tracing.TracingJson;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Sandbox operation spans, mirroring {@code withSandboxSpan} in
 * {@code packages/agentic/src/sandbox/runtime/spans.ts}.
 *
 * <p>Every operation emits a {@code sandbox_operation} start/end/error event and, when tracing is
 * active (ambient trace or explicit parent), wraps the callback in a custom span carrying
 * {@code {name, data}}. The JavaScript version awaits the events and the callback because it is
 * async; this port is synchronous, so events are emitted inline.</p>
 */
public final class SandboxSpans {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SandboxSpans() {
    }

    /** Runs the callback without any parent span, still emitting the operation events. */
    public static <T> T withSandboxSpan(String name, Map<String, Object> data,
                                        Function<Span<SpanData.CustomSpanData>, T> fn) {
        return emit(name, data, fn, null, null);
    }

    /** Runs the callback under an explicit parent span. */
    public static <T> T withSandboxSpan(String name, Map<String, Object> data,
                                        Function<Span<SpanData.CustomSpanData>, T> fn,
                                        Span<?> parent) {
        return emit(name, data, fn, parent, null);
    }

    /** Runs the callback under an explicit parent trace. */
    public static <T> T withSandboxSpan(String name, Map<String, Object> data,
                                        Function<Span<SpanData.CustomSpanData>, T> fn,
                                        Trace parent) {
        return emit(name, data, fn, null, parent);
    }

    /** Convenience overload for callers that only care about the events. */
    public static void withSandboxSpan(String name, Map<String, Object> data, Runnable fn) {
        emit(name, data, span -> {
            fn.run();
            return null;
        }, null, null);
    }

    // ------------------------------------------------------------------
    // internals
    // ------------------------------------------------------------------

    private static <T> T emit(String name, Map<String, Object> data,
                              Function<Span<SpanData.CustomSpanData>, T> fn,
                              Span<?> spanParent, Trace traceParent) {
        long startedAt = System.currentTimeMillis();
        Map<String, Object> payload = copy(data);
        SandboxEvents.emit(new SandboxEvent(name, SandboxEventPhase.START,
                Instant.ofEpochMilli(startedAt).toString(), copy(payload), null, null));

        boolean hasAmbientTrace = TracingContext.getCurrentTrace() != null;
        if (!hasAmbientTrace && spanParent == null && traceParent == null) {
            return runWithEvents(name, payload, startedAt, fn, null);
        }

        ObjectNode spanData = TracingJson.obj();
        spanData.set("name", MAPPER.valueToTree(name));
        spanData.set("data", MAPPER.valueToTree(copy(payload)));
        CreateSpanOptions<SpanData.CustomSpanData> options =
                CreateSpanOptions.of(new SpanData.CustomSpanData(name, spanData));

        Function<Span<SpanData.CustomSpanData>, T> body =
                span -> runWithEvents(name, payload, startedAt, fn, span);

        if (!hasAmbientTrace && traceParent != null) {
            options.traceId(traceParent.traceId());
            return TracingContext.withTraceContext(new TracingContext.TraceContextSnapshot(traceParent, null),
                    () -> CreateSpans.withCustomSpan(body, options));
        }
        if (!hasAmbientTrace && spanParent != null) {
            Trace trace = new Trace(new TraceOptions(spanParent.traceId(), "Agent workflow", null,
                    spanParent.traceMetadata(), null, spanParent.tracingApiKey()),
                    Tracing.defaultProcessor());
            return TracingContext.withTraceContext(new TracingContext.TraceContextSnapshot(trace, spanParent),
                    () -> CreateSpans.withCustomSpan(body, options.parentId(spanParent.spanId())));
        }
        if (spanParent != null) {
            options.parentId(spanParent.spanId());
        }
        return CreateSpans.withCustomSpan(body, options);
    }

    private static <T> T runWithEvents(String name, Map<String, Object> data, long startedAt,
                                       Function<Span<SpanData.CustomSpanData>, T> fn,
                                       Span<SpanData.CustomSpanData> span) {
        try {
            T result = fn.apply(span);
            SandboxEvents.emit(new SandboxEvent(name, SandboxEventPhase.END,
                    Instant.now().toString(), copy(data),
                    System.currentTimeMillis() - startedAt, null));
            return result;
        } catch (RuntimeException error) {
            SandboxEventError serialized = SandboxEventSinks.serializeError(error);
            recordSandboxSpanError(span, serialized);
            SandboxEvents.emit(new SandboxEvent(name, SandboxEventPhase.ERROR,
                    Instant.now().toString(), copy(data),
                    System.currentTimeMillis() - startedAt, serialized));
            throw error;
        }
    }

    private static void recordSandboxSpanError(Span<SpanData.CustomSpanData> span,
                                               SandboxEventError error) {
        if (span == null) {
            return;
        }
        JsonNode raw = span.spanData() != null ? span.spanData().data() : null;
        if (!(raw instanceof ObjectNode node)) {
            return;
        }
        node.set("error", MAPPER.valueToTree(error.toJson()));
        if (error.retryable() == null) {
            node.putNull("error_retryable");
        } else {
            node.put("error_retryable", error.retryable());
        }
    }

    private static Map<String, Object> copy(Map<String, Object> data) {
        return data == null ? Map.of() : new LinkedHashMap<>(data);
    }
}


