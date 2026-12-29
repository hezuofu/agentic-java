package io.agenticbox.tracing;

/**
 * Interface for processing traces and spans, mirroring {@code TracingProcessor}
 * in {@code packages/agentic/src/tracing/processor.ts}.
 *
 * <p>This port is synchronous: lifecycle callbacks return immediately. The batch
 * processor still buffers and exports on its own scheduler.</p>
 */
public interface TracingProcessor {
    /** Starts any background work (e.g. an export loop). Default no-op. */
    default void start() {
    }

    void onTraceStart(Trace trace);

    void onTraceEnd(Trace trace);

    void onSpanStart(Span<?> span);

    void onSpanEnd(Span<?> span);

    /**
     * Receives the call ID for a runner function tool after span start. Default
     * no-op; only processors that opt in (and therefore expose potentially
     * sensitive IDs) override it.
     */
    default void onFunctionToolCallId(Span<SpanData.FunctionSpanData> span, String callId) {
    }

    void shutdown(long timeoutMillis);

    void forceFlush();
}
