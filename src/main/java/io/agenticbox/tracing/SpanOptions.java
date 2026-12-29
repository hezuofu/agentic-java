package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/** Mirrors {@code SpanOptions} in {@code packages/agentic/src/tracing/spans.ts}. */
public record SpanOptions<TData extends SpanData>(String traceId, String spanId, String parentId,
                                                  TData data, Map<String, JsonNode> traceMetadata,
                                                  String startedAt, String endedAt,
                                                  SpanError error, String tracingApiKey) {
    public SpanOptions {
        if (traceId == null) {
            throw new IllegalArgumentException("traceId is required");
        }
        if (data == null) {
            throw new IllegalArgumentException("data is required");
        }
        traceMetadata = traceMetadata == null ? null : Map.copyOf(traceMetadata);
    }

    @Override public Map<String, JsonNode> traceMetadata() {
        return traceMetadata == null ? null : Map.copyOf(traceMetadata);
    }
}
