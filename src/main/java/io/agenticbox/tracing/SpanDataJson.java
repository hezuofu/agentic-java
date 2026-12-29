package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Serializes {@link SpanData} into the exported {@code span_data} JSON shape,
 * mirroring {@code serializeSpanData}/{@code serializeRunnerUsage} in
 * {@code packages/agentic/src/tracing/spans.ts}.
 *
 * <p>Runner-created {@code task}/{@code turn} spans are flattened into
 * {@code custom} spans carrying an {@code sdk_span_type} marker so third-party
 * exporters that do not understand the runner hierarchy can still ingest them.</p>
 */
public final class SpanDataJson {
    private SpanDataJson() {}

    public static ObjectNode serialize(SpanData data) {
        if (data instanceof SpanData.TaskSpanData task) {
            ObjectNode inner = TracingJson.obj();
            inner.put("sdk_span_type", "task");
            inner.put("name", task.name());
            TracingJson.putIfNotNull(inner, "usage", task.usage() == null ? null : task.usage().toJson());
            ObjectNode custom = TracingJson.obj();
            custom.put("type", "custom");
            custom.put("name", "task");
            custom.set("data", inner);
            return custom;
        }
        if (data instanceof SpanData.TurnSpanData turn) {
            ObjectNode inner = TracingJson.obj();
            inner.put("sdk_span_type", "turn");
            inner.put("turn", turn.turn());
            inner.put("agent_name", turn.agent_name());
            TracingJson.putIfNotNull(inner, "usage", turn.usage() == null ? null : turn.usage().toJson());
            ObjectNode custom = TracingJson.obj();
            custom.put("type", "custom");
            custom.put("name", "turn");
            custom.set("data", inner);
            return custom;
        }
        return data.toJson();
    }
}
