package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Rebuilds a {@link Span} from its exported {@code toJson()} form, mirroring
 * {@code deserializeSpan} in {@code packages/agentic/src/runState.ts}. Used when a run resumes
 * from a durable checkpoint: the restored agent span keeps its span id, parent and timing so the
 * resumed spans continue the same tree instead of starting a detached one.
 */
public final class SpanDeserializer {
    private SpanDeserializer() {}

    /** Rebuilds one span, using the trace's own processor for future lifecycle events. */
    public static Span<?> deserialize(Trace trace, JsonNode json) {
        return deserialize(trace, json, null);
    }

    /**
     * Rebuilds one span under {@code trace}, recursing into {@code previous_span} when present.
     * A caller-supplied processor wins over the trace's, which is how a test can observe the
     * restored span's later lifecycle.
     */
    public static Span<?> deserialize(Trace trace, JsonNode json, TracingProcessor processor) {
        if (trace == null) {
            throw new IllegalArgumentException("A trace is required to restore a span");
        }
        if (json == null || !json.isObject()) {
            throw new IllegalArgumentException("Serialized span must be an object");
        }
        SpanData data = SpanDataJson.parse(json.get("span_data"));
        SpanOptions<SpanData> options = new SpanOptions<>(trace.traceId(), text(json, "id"),
                nullableText(json, "parent_id"), data, trace.metadata(),
                nullableText(json, "started_at"), nullableText(json, "ended_at"),
                error(json.get("error")), nullableText(json, "tracing_api_key"));
        Span<SpanData> span = new Span<>(options, processor != null
                ? processor
                : Tracing.getGlobalTraceProvider().processor());
        JsonNode previous = json.get("previous_span");
        if (previous != null && !previous.isNull()) {
            span.previousSpan(deserialize(trace, previous, processor));
        }
        return span;
    }

    private static SpanError error(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        String message = node.path("message").asText("");
        JsonNode data = node.get("data");
        return data == null || data.isNull()
                ? new SpanError(message)
                : new SpanError(message, data);
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? "" : value.asText();
    }

    private static String nullableText(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }
}
