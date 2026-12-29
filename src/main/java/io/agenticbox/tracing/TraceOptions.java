package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/** Mirrors {@code TraceOptions} in {@code packages/agentic/src/tracing/traces.ts}. */
public record TraceOptions(String traceId, String name, String groupId,
                           Map<String, JsonNode> metadata, Boolean started, String tracingApiKey) {
    public TraceOptions {
        metadata = metadata == null ? null : Map.copyOf(metadata);
    }

    @Override public Map<String, JsonNode> metadata() {
        return metadata == null ? null : Map.copyOf(metadata);
    }

    public static TraceOptions of(String name) {
        return new TraceOptions(null, name, null, null, null, null);
    }
}
