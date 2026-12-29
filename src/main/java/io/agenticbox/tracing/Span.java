package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.Objects;

/**
 * A tracing span, mirroring {@code Span} in
 * {@code packages/agentic/src/tracing/spans.ts}.
 *
 * <p>Spans are created by {@link TraceProvider#createSpan} and are wired to a
 * {@link TracingProcessor}. {@code start()}/{@code end()} timestamp the span and
 * fan out lifecycle events to the processor. {@code toJson()} produces the
 * wire-compatible export object.</p>
 */
public class Span<TData extends SpanData> {
    public final String type = "trace.span";

    private final TData data;
    private final String traceId;
    private final String spanId;
    private final String parentId;
    private final Map<String, JsonNode> traceMetadata;
    private final TracingProcessor processor;

    private String startedAt;
    private String endedAt;
    private SpanError error;
    private String tracingApiKey;
    private Span<?> previousSpan;
    private MultiTracingProcessor.FunctionToolCallIdCapture notifyCallId;

    public Span(SpanOptions<TData> options, TracingProcessor processor) {
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(processor, "processor");
        this.traceId = options.traceId();
        this.spanId = options.spanId() != null ? options.spanId() : TracingIds.generateSpanId();
        this.data = options.data();
        this.processor = processor;
        this.parentId = options.parentId();
        this.traceMetadata = options.traceMetadata();
        this.error = options.error();
        this.startedAt = options.startedAt();
        this.endedAt = options.endedAt();
        this.tracingApiKey = options.tracingApiKey();
    }

    public String traceId() {
        return traceId;
    }

    public TData spanData() {
        return data;
    }

    public Map<String, JsonNode> traceMetadata() {
        return traceMetadata == null ? null : Map.copyOf(traceMetadata);
    }

    public String spanId() {
        return spanId;
    }

    public String parentId() {
        return parentId;
    }

    public Span<?> previousSpan() {
        return previousSpan;
    }

    public void previousSpan(Span<?> span) {
        this.previousSpan = span;
    }

    public SpanError error() {
        return error;
    }

    public String startedAt() {
        return startedAt;
    }

    public String endedAt() {
        return endedAt;
    }

    public String tracingApiKey() {
        return tracingApiKey;
    }

    public void start() {
        if (startedAt != null) {
            TracingLog.warn("Span already started");
            return;
        }

        startedAt = TracingIds.timeIso();
        MultiTracingProcessor.FunctionToolCallIdCapture notify = null;
        if ("function".equals(data.type()) && processor instanceof MultiTracingProcessor multi) {
            notify = multi.captureFunctionToolCallId((Span<SpanData.FunctionSpanData>) this);
        }
        try {
            processor.onSpanStart(this);
        } catch (RuntimeException e) {
            TracingLog.error("Tracing processor failed during span start", e);
        }
        if (notify != null) {
            notifyCallId = notify;
        }
    }

    public void end() {
        notifyCallId = null;
        if (endedAt != null) {
            if (SensitiveData.redacted()) {
                TracingLog.debug("Span already finished. Span data is redacted.");
            } else {
                TracingLog.debug("Span already finished");
            }
            return;
        }

        endedAt = TracingIds.timeIso();
        try {
            processor.onSpanEnd(this);
        } catch (RuntimeException e) {
            TracingLog.error("Tracing processor failed during span end", e);
        }
    }

    public void setError(SpanError spanError) {
        this.error = spanError;
    }

    /**
     * Associates a runner function-tool call ID with this started span. Only the
     * runner calls this; see {@code _notifyFunctionToolCallId} in the TS SDK.
     */
    public void notifyFunctionToolCallId(String callId) {
        MultiTracingProcessor.FunctionToolCallIdCapture notify = notifyCallId;
        notifyCallId = null;
        if (notify != null) {
            notify.accept(callId);
        }
    }

    public Span<TData> clone() {
        Span<TData> span = new Span<>(
                new SpanOptions<>(traceId, spanId, parentId, data, traceMetadata, startedAt, endedAt,
                        error, tracingApiKey),
                processor);
        span.previousSpan = previousSpan == null ? null : previousSpan.clone();
        return span;
    }

    /**
     * Serializes the span for export. Private span payload fields (keys prefixed
     * with {@code _}) are removed, mirroring {@code removePrivateFields}. The
     * tracing API key is never included here; use {@link #toJson(boolean)} when
     * intentionally persisting exporter credentials.
     */
    public JsonNode toJson() {
        return toJson(false);
    }

    public JsonNode toJson(boolean includeTracingApiKey) {
        ObjectNode node = TracingJson.obj();
        node.put("object", type);
        node.put("id", spanId);
        node.put("trace_id", traceId);
        node.put("parent_id", parentId);
        node.put("started_at", startedAt);
        node.put("ended_at", endedAt);
        node.set("span_data", removePrivateFields(SpanDataJson.serialize(data)));
        node.set("error", error == null ? NullNode.instance : serializeError(error));
        if (includeTracingApiKey && tracingApiKey != null) {
            node.put("tracing_api_key", tracingApiKey);
        }
        return node;
    }

    private static ObjectNode serializeError(SpanError spanError) {
        ObjectNode node = TracingJson.obj();
        node.put("message", spanError.message());
        node.set("data", spanError.data() == null ? NullNode.instance : spanError.data());
        return node;
    }

    static ObjectNode removePrivateFields(ObjectNode node) {
        ObjectNode cleaned = TracingJson.obj();
        var it = node.fields();
        while (it.hasNext()) {
            var entry = it.next();
            if (!entry.getKey().startsWith("_")) {
                cleaned.set(entry.getKey(), entry.getValue());
            }
        }
        return cleaned;
    }
}
