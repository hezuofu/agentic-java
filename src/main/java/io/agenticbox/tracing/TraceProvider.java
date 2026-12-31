package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * Creates traces and spans and owns the set of registered processors, mirroring
 * {@code TraceProvider} in {@code packages/agentic/src/tracing/provider.ts}.
 */
public class TraceProvider {
    private final MultiTracingProcessor multiProcessor;
    private boolean disabled;
    private TracingIds.TracingIdGenerator idGenerator;

    public TraceProvider() {
        this(TraceProviderOptions.DEFAULT);
    }

    public TraceProvider(TraceProviderOptions options) {
        this.multiProcessor = new MultiTracingProcessor();
        this.disabled = TracingConfig.disabled();
        this.idGenerator = resolveIdGenerator(options == null ? null : options.generateTraceId(),
                options == null ? null : options.generateSpanId());
    }

    private static TracingIds.TracingIdGenerator resolveIdGenerator(
            java.util.function.Supplier<String> generateTraceId,
            java.util.function.Supplier<String> generateSpanId) {
        return new TracingIds.TracingIdGenerator() {
            @Override public String generateTraceId() {
                return generateTraceId != null ? generateTraceId.get() : TracingIds.generateTraceId();
            }

            @Override public String generateSpanId() {
                return generateSpanId != null ? generateSpanId.get() : TracingIds.generateSpanId();
            }
        };
    }

    /**
     * The dispatcher this provider installs on the traces and spans it creates. Restored objects
     * must report to it as well, otherwise their lifecycle events bypass the registered processors.
     */
    public TracingProcessor processor() {
        return multiProcessor;
    }

    public void registerProcessor(TracingProcessor processor) {
        multiProcessor.addTraceProcessor(processor);
    }

    public void setProcessors(java.util.List<TracingProcessor> processors) {
        multiProcessor.setProcessors(processors);
    }

    public Trace getCurrentTrace() {
        return TracingContext.getCurrentTrace();
    }

    public Span<?> getCurrentSpan() {
        return TracingContext.getCurrentSpan();
    }

    public void setDisabled(boolean disabled) {
        this.disabled = disabled;
    }

    public void setIdGenerator(TraceProviderOptions options) {
        this.idGenerator = resolveIdGenerator(options == null ? null : options.generateTraceId(),
                options == null ? null : options.generateSpanId());
    }

    public String generateTraceId() {
        return idGenerator.generateTraceId();
    }

    public String generateSpanId() {
        return idGenerator.generateSpanId();
    }

    public void startExportLoop() {
        multiProcessor.start();
    }

    public void dispatchTrace(Trace trace) {
        if (disabled) {
            TracingLog.debug("Tracing is disabled. Not dispatching trace.");
            return;
        }
        multiProcessor.dispatchTrace(trace);
    }

    public void dispatchSpan(Span<?> span) {
        if (disabled) {
            TracingLog.debug("Tracing is disabled. Not dispatching span.");
            return;
        }
        multiProcessor.dispatchSpan(span);
    }

    public void dispatchSpanStart(Span<?> span) {
        if (disabled) {
            TracingLog.debug("Tracing is disabled. Not dispatching span start.");
            return;
        }
        multiProcessor.dispatchSpanStart(span);
    }

    public void dispatchSpanEnd(Span<?> span) {
        if (disabled) {
            TracingLog.debug("Tracing is disabled. Not dispatching span end.");
            return;
        }
        multiProcessor.dispatchSpanEnd(span);
    }

    public Trace createTrace(TraceOptions options) {
        if (disabled) {
            TracingLog.debug("Tracing is disabled. Not creating trace.");
            return new NoopTrace();
        }
        TraceOptions resolved = options == null ? new TraceOptions(null, null, null, null, null, null) : options;
        String traceId = resolved.traceId() != null ? resolved.traceId() : generateTraceId();
        String name = resolved.name() != null ? resolved.name() : "Agent workflow";
        if (SensitiveData.redacted()) {
            TracingLog.debug("Creating trace. Trace data is redacted.");
        } else {
            TracingLog.debug("Creating trace " + traceId + " with name " + name);
        }
        return new Trace(new TraceOptions(traceId, name, resolved.groupId(), resolved.metadata(),
                resolved.started(), resolved.tracingApiKey()), multiProcessor);
    }

    // ------------------------------------------------------------------
    // createSpan overloads
    // ------------------------------------------------------------------

    public <TData extends SpanData> Span<TData> createSpan(CreateSpanOptions<TData> options) {
        return createSpan(options, (Span<?>) null, (Trace) null);
    }

    public <TData extends SpanData> Span<TData> createSpan(CreateSpanOptions<TData> options, Span<?> parent) {
        return createSpan(options, parent, null);
    }

    public <TData extends SpanData> Span<TData> createSpan(CreateSpanOptions<TData> options, Trace parent) {
        return createSpan(options, null, parent);
    }

    private <TData extends SpanData> Span<TData> createSpan(
            CreateSpanOptions<TData> options, Span<?> spanParent, Trace traceParent) {
        if (disabled || options.disabled) {
            TracingLog.debug("Tracing is disabled. Not creating span.");
            return new NoopSpan<>(options.data, multiProcessor);
        }
        if (TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(options.spanId)) {
            TracingLog.debug("Span id is no-op, returning NoopSpan");
            return new NoopSpan<>(options.data, multiProcessor);
        }

        String parentId = null;
        String traceId;
        String tracingApiKey = null;
        Map<String, JsonNode> traceMetadata = null;

        if (spanParent == null && traceParent == null) {
            Trace currentTrace = TracingContext.getCurrentTrace();
            Span<?> currentSpan = TracingContext.getCurrentSpan();

            if (currentTrace == null) {
                TracingLog.debug("No active trace. Make sure to start a trace with `withTrace()` first. "
                        + "Returning NoopSpan.");
                return new NoopSpan<>(options.data, multiProcessor);
            }
            if (isNoop(currentSpan) || isNoopTrace(currentTrace)) {
                TracingLog.debug("Parent is no-op, returning NoopSpan");
                return new NoopSpan<>(options.data, multiProcessor);
            }

            traceId = currentTrace.traceId();
            tracingApiKey = currentTrace.tracingApiKey();
            traceMetadata = currentTrace.metadata();
            if (currentSpan != null) {
                parentId = currentSpan.spanId();
            }
        } else if (traceParent != null) {
            if (isNoopTrace(traceParent)) {
                TracingLog.debug("Parent trace is no-op, returning NoopSpan");
                return new NoopSpan<>(options.data, multiProcessor);
            }
            traceId = traceParent.traceId();
            tracingApiKey = traceParent.tracingApiKey();
            traceMetadata = traceParent.metadata();
        } else {
            if (isNoop(spanParent)) {
                TracingLog.debug("Parent span is no-op, returning NoopSpan");
                return new NoopSpan<>(options.data, multiProcessor);
            }
            parentId = spanParent.spanId();
            traceId = spanParent.traceId();
            tracingApiKey = spanParent.tracingApiKey();
            traceMetadata = spanParent.traceMetadata();
        }

        if (traceId == null || TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(traceId)) {
            TracingLog.error("No traceId found. Make sure to start a trace with `withTrace()` first. "
                    + "Returning NoopSpan.");
            return new NoopSpan<>(options.data, multiProcessor);
        }

        String spanId = options.spanId != null ? options.spanId : generateSpanId();
        if (TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(spanId)) {
            TracingLog.debug("Span id is no-op, returning NoopSpan");
            return new NoopSpan<>(options.data, multiProcessor);
        }

        Map<String, JsonNode> resolvedMetadata = traceMetadata != null ? traceMetadata : options.traceMetadata;
        String resolvedApiKey = tracingApiKey != null ? tracingApiKey : options.tracingApiKey;

        if (SensitiveData.redacted()) {
            TracingLog.debug("Creating span. Span data is redacted.");
        } else {
            TracingLog.debug("Creating span " + spanId);
        }

        return new Span<>(new SpanOptions<>(traceId, spanId, parentId, options.data, resolvedMetadata,
                options.startedAt, options.endedAt, options.error, resolvedApiKey), multiProcessor);
    }

    public void shutdown(long timeoutMillis) {
        multiProcessor.shutdown(timeoutMillis);
    }

    public void forceFlush() {
        multiProcessor.forceFlush();
    }

    private static boolean isNoop(Span<?> span) {
        // A null current span is a normal "no parent span" state, not a no-op; the
        // TS SDK only short-circuits on an actual NoopSpan or a no-op id.
        if (span == null) {
            return false;
        }
        return span instanceof NoopSpan
                || TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(span.spanId())
                || TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(span.traceId());
    }

    private static boolean isNoopTrace(Trace trace) {
        if (trace == null) {
            return false;
        }
        return trace instanceof NoopTrace
                || TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(trace.traceId());
    }
}
