package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * Mutable span-creation options mirroring {@code CreateSpanOptions}
 * ({@code Omit<SpanOptions, 'traceId'> & { traceId?: string; disabled?: boolean }})
 * in {@code packages/agentic/src/tracing/provider.ts}.
 *
 * <p>{@code traceId} is optional so callers can let the provider resolve it from
 * the ambient trace/span context.</p>
 */
public class CreateSpanOptions<TData extends SpanData> {
    public String traceId;
    public String spanId;
    public String parentId;
    public TData data;
    public Map<String, JsonNode> traceMetadata;
    public String startedAt;
    public String endedAt;
    public SpanError error;
    public String tracingApiKey;
    public boolean disabled;

    public CreateSpanOptions() {
    }

    public static <TData extends SpanData> CreateSpanOptions<TData> of(TData data) {
        return new CreateSpanOptions<TData>().data(data);
    }

    public CreateSpanOptions<TData> traceId(String value) { traceId = value; return this; }
    public CreateSpanOptions<TData> spanId(String value) { spanId = value; return this; }
    public CreateSpanOptions<TData> parentId(String value) { parentId = value; return this; }
    public CreateSpanOptions<TData> data(TData value) { data = value; return this; }
    public CreateSpanOptions<TData> traceMetadata(Map<String, JsonNode> value) { traceMetadata = value; return this; }
    public CreateSpanOptions<TData> startedAt(String value) { startedAt = value; return this; }
    public CreateSpanOptions<TData> endedAt(String value) { endedAt = value; return this; }
    public CreateSpanOptions<TData> error(SpanError value) { error = value; return this; }
    public CreateSpanOptions<TData> tracingApiKey(String value) { tracingApiKey = value; return this; }
    public CreateSpanOptions<TData> disabled(boolean value) { disabled = value; return this; }
}
