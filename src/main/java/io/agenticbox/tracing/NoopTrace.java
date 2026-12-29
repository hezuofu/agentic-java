package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;

/** No-op trace returned when tracing is disabled. */
public class NoopTrace extends Trace {
    public NoopTrace() {
        super(new TraceOptions(TracingIds.NOOP_TRACE_OR_SPAN_ID, null, null, null, null, null), null);
    }

    @Override public void start() {
        // no-op
    }

    @Override public void end() {
        // no-op
    }

    @Override public JsonNode toJson() {
        return null;
    }

    @Override public JsonNode toJson(boolean includeTracingApiKey) {
        return null;
    }
}
