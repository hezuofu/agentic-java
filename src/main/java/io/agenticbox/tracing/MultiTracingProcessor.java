package io.agenticbox.tracing;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Fans out trace/span lifecycles to a list of processors, mirroring
 * {@code MultiTracingProcessor} in {@code packages/agentic/src/tracing/processor.ts}.
 *
 * <p>Also supports re-dispatching completed lifecycles without mutating the
 * trace/span state ({@code dispatchTrace}/{@code dispatchSpan} and the start/end
 * variants), and captures {@code onFunctionToolCallId} recipients for runner
 * function tool spans.</p>
 */
public class MultiTracingProcessor implements TracingProcessor {
    private final List<TracingProcessor> processors = new ArrayList<>();

    /** Captures a function-tool call-ID notification for a started span. */
    @FunctionalInterface
    public interface FunctionToolCallIdCapture {
        void accept(String callId);
    }

    @Override
    public void start() {
        for (TracingProcessor processor : processors) {
            processor.start();
        }
    }

    public void addTraceProcessor(TracingProcessor processor) {
        processors.add(Objects.requireNonNull(processor, "processor"));
    }

    public void setProcessors(List<TracingProcessor> newProcessors) {
        TracingLog.debug("Shutting down old processors");
        for (TracingProcessor processor : processors) {
            try {
                processor.shutdown(0);
            } catch (RuntimeException e) {
                TracingLog.error("Failed to shut down tracing processor", e);
            }
        }
        processors.clear();
        if (newProcessors != null) {
            processors.addAll(newProcessors);
        }
    }

    /**
     * Captures the recipients before any start handler can replace them. Returns
     * {@code null} when there are no processors. The returned capture is a
     * no-op if the processor list was replaced after capture.
     */
    public FunctionToolCallIdCapture captureFunctionToolCallId(Span<SpanData.FunctionSpanData> span) {
        final List<TracingProcessor> captured = new ArrayList<>(processors);
        return callId -> {
            if (captured != processors) {
                return;
            }
            for (TracingProcessor processor : captured) {
                try {
                    processor.onFunctionToolCallId(span, callId);
                } catch (RuntimeException e) {
                    TracingLog.error("Tracing processor failed during onFunctionToolCallId");
                }
            }
        };
    }

    @Override
    public void onTraceStart(Trace trace) {
        for (TracingProcessor processor : processors) {
            processor.onTraceStart(trace);
        }
    }

    @Override
    public void onTraceEnd(Trace trace) {
        for (TracingProcessor processor : processors) {
            processor.onTraceEnd(trace);
        }
    }

    @Override
    public void onSpanStart(Span<?> span) {
        for (TracingProcessor processor : processors) {
            processor.onSpanStart(span);
        }
    }

    @Override
    public void onSpanEnd(Span<?> span) {
        for (TracingProcessor processor : processors) {
            processor.onSpanEnd(span);
        }
    }

    /** Dispatches a completed trace lifecycle without calling {@code Trace.start()}/{@code end()}. */
    public void dispatchTrace(Trace trace) {
        if (trace == null || TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(trace.traceId())) {
            return;
        }
        onTraceStart(trace);
        onTraceEnd(trace);
    }

    /** Dispatches a completed span lifecycle without calling {@code Span.start()}/{@code end()}. */
    public void dispatchSpan(Span<?> span) {
        if (isNoopSpan(span)) {
            return;
        }
        onSpanStart(span);
        onSpanEnd(span);
    }

    public void dispatchSpanStart(Span<?> span) {
        if (isNoopSpan(span)) {
            return;
        }
        onSpanStart(span);
    }

    public void dispatchSpanEnd(Span<?> span) {
        if (isNoopSpan(span)) {
            return;
        }
        onSpanEnd(span);
    }

    static boolean isNoopSpan(Span<?> span) {
        return span == null
                || TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(span.traceId())
                || TracingIds.NOOP_TRACE_OR_SPAN_ID.equals(span.spanId());
    }

    @Override
    public void shutdown(long timeoutMillis) {
        for (TracingProcessor processor : processors) {
            processor.shutdown(timeoutMillis);
        }
    }

    @Override
    public void forceFlush() {
        for (TracingProcessor processor : processors) {
            processor.forceFlush();
        }
    }
}
