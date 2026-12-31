package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/**
 * A tracing trace, mirroring {@code Trace} in
 * {@code packages/agentic/src/tracing/traces.ts}. One trace wraps a top-level
 * runner invocation and owns the task/turn/agent span hierarchy.
 */
public class Trace {
    public final String type = "trace";

    private final String traceId;
    private final String name;
    private final String groupId;
    private final Map<String, JsonNode> metadata;
    private final String tracingApiKey;
    private final TracingProcessor processor;
    private boolean started;

    public Trace(TraceOptions options, TracingProcessor processor) {
        this.traceId = options.traceId() != null ? options.traceId() : TracingIds.generateTraceId();
        this.name = options.name() != null ? options.name() : "Agent workflow";
        this.groupId = options.groupId();
        this.metadata = options.metadata() == null ? Map.of() : Map.copyOf(options.metadata());
        this.tracingApiKey = options.tracingApiKey();
        this.processor = processor != null ? processor : Tracing.defaultProcessor();
        this.started = Boolean.TRUE.equals(options.started());
    }

    /**
     * Rebuilds a trace from its exported {@link #toJson()} form, mirroring how a resumed run
     * restores the trace stored in its checkpoint. The restored trace has not been "started" in
     * this process, so the invocation that adopts it re-announces it to processors.
     */
    public static Trace fromJson(JsonNode node, TracingProcessor processor) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Serialized trace must be an object");
        }
        JsonNode groupNode = node.get("group_id");
        JsonNode metadataNode = node.get("metadata");
        java.util.LinkedHashMap<String, JsonNode> metadata = new java.util.LinkedHashMap<>();
        if (metadataNode != null && metadataNode.isObject()) {
            var it = metadataNode.fields();
            while (it.hasNext()) {
                var entry = it.next();
                metadata.put(entry.getKey(), entry.getValue());
            }
        }
        TraceOptions options = new TraceOptions(
                text(node, "id"),
                text(node, "workflow_name"),
                groupNode == null || groupNode.isNull() ? null : groupNode.asText(),
                metadata.isEmpty() ? null : metadata,
                null,
                text(node, "tracing_api_key"));
        return new Trace(options,
                processor != null ? processor : Tracing.getGlobalTraceProvider().processor());
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }

    public String type() {
        return type;
    }

    public String traceId() {
        return traceId;
    }

    public String name() {
        return name;
    }

    public String groupId() {
        return groupId;
    }

    public Map<String, JsonNode> metadata() {
        return metadata == null ? null : Map.copyOf(metadata);
    }

    public String tracingApiKey() {
        return tracingApiKey;
    }

    public boolean started() {
        return started;
    }

    public void start() {
        if (started) {
            return;
        }
        started = true;
        processor.onTraceStart(this);
    }

    public void end() {
        if (!started) {
            return;
        }
        started = false;
        processor.onTraceEnd(this);
    }

    public Trace clone() {
        return new Trace(new TraceOptions(traceId, name, groupId, metadata, started, tracingApiKey), processor);
    }

    /**
     * Serializes the trace for export/persistence. Set {@code includeTracingApiKey}
     * only when intentionally persisting exporter credentials.
     */
    public JsonNode toJson() {
        return toJson(false);
    }

    public JsonNode toJson(boolean includeTracingApiKey) {
        ObjectNode node = TracingJson.obj();
        node.put("object", type);
        node.put("id", traceId);
        node.put("workflow_name", name);
        node.set("group_id", groupId == null ? NullNode.instance : TracingJson.tree(groupId));
        node.set("metadata", metadata == null ? NullNode.instance : TracingJson.tree(metadata));
        if (includeTracingApiKey && tracingApiKey != null) {
            node.put("tracing_api_key", tracingApiKey);
        }
        return node;
    }
}
