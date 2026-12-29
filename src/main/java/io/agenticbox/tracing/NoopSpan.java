package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;

/** No-op span returned when tracing is disabled or no active trace exists. */
public class NoopSpan<TData extends SpanData> extends Span<TData> {
    public NoopSpan(TData data, TracingProcessor processor) {
        super(new SpanOptions<>(TracingIds.NOOP_TRACE_OR_SPAN_ID, TracingIds.NOOP_TRACE_OR_SPAN_ID,
                null, data, null, null, null, null, null), processor);
    }

    @Override public void start() {
        // no-op
    }

    @Override public void end() {
        // no-op
    }

    @Override public void setError(SpanError spanError) {
        // no-op
    }

    @Override public JsonNode toJson() {
        return null;
    }

    @Override public JsonNode toJson(boolean includeTracingApiKey) {
        return null;
    }
}
