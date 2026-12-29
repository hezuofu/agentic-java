package io.agenticbox.tracing;

import io.agenticbox.model.ModelTracing;
import java.util.List;

/**
 * Top-level tracing facade mirroring {@code packages/agentic/src/tracing/index.ts}.
 * Holds the process-wide {@link TraceProvider} singleton and the default
 * exporter/processor used by {@link Trace}.
 */
public final class Tracing {
    private static volatile TraceProvider globalProvider;
    private static volatile TracingExporter defaultExporter;
    private static volatile TracingProcessor defaultProcessor;

    private Tracing() {
    }

    /** Returns the process-wide trace provider, creating it lazily. */
    public static TraceProvider getGlobalTraceProvider() {
        TraceProvider provider = globalProvider;
        if (provider == null) {
            synchronized (Tracing.class) {
                if (globalProvider == null) {
                    globalProvider = new TraceProvider(TraceProviderOptions.DEFAULT);
                }
                provider = globalProvider;
            }
        }
        return provider;
    }

    public static void addTraceProcessor(TracingProcessor processor) {
        getGlobalTraceProvider().registerProcessor(processor);
    }

    public static void setTraceProcessors(List<TracingProcessor> processors) {
        getGlobalTraceProvider().setProcessors(processors);
    }

    public static void setTracingDisabled(boolean disabled) {
        TracingConfig.setDisabled(disabled);
        getGlobalTraceProvider().setDisabled(disabled);
    }

    public static void setTracingIdGenerator(TraceProviderOptions options) {
        getGlobalTraceProvider().setIdGenerator(options);
    }

    public static void dispatchTrace(Trace trace) {
        getGlobalTraceProvider().dispatchTrace(trace);
    }

    public static void dispatchSpan(Span<?> span) {
        getGlobalTraceProvider().dispatchSpan(span);
    }

    public static void dispatchSpanStart(Span<?> span) {
        getGlobalTraceProvider().dispatchSpanStart(span);
    }

    public static void dispatchSpanEnd(Span<?> span) {
        getGlobalTraceProvider().dispatchSpanEnd(span);
    }

    public static void startTraceExportLoop() {
        getGlobalTraceProvider().startExportLoop();
    }

    /** Shuts down the global provider (drains buffered spans). */
    public static void shutdown(long timeoutMillis) {
        getGlobalTraceProvider().shutdown(timeoutMillis);
    }

    public static void forceFlush() {
        getGlobalTraceProvider().forceFlush();
    }

    /** Lazily-created console exporter. */
    public static TracingExporter defaultExporter() {
        TracingExporter exporter = defaultExporter;
        if (exporter == null) {
            synchronized (Tracing.class) {
                if (defaultExporter == null) {
                    defaultExporter = new ConsoleSpanExporter();
                }
                exporter = defaultExporter;
            }
        }
        return exporter;
    }

    /** Lazily-created batch processor wrapping {@link #defaultExporter()}. */
    public static TracingProcessor defaultProcessor() {
        TracingProcessor processor = defaultProcessor;
        if (processor == null) {
            synchronized (Tracing.class) {
                if (defaultProcessor == null) {
                    defaultProcessor = new BatchTraceProcessor(defaultExporter());
                }
                processor = defaultProcessor;
            }
        }
        return processor;
    }

    /** Global disabled flag consulted by exporters. */
    public static boolean isTracingDisabled() {
        return TracingConfig.disabled();
    }

    /**
     * Mirrors {@code getTracing(tracingDisabled, traceIncludeSensitiveData)} from
     * {@code runner/tracing.ts}: disabled tracing yields
     * {@link ModelTracing#DISABLED}, tracing with sensitive data yields
     * {@link ModelTracing#ENABLED}, and everything else yields
     * {@link ModelTracing#ENABLED_WITHOUT_DATA} (spans without payloads).
     */
    public static ModelTracing modelTracing(boolean tracingDisabled, boolean includeSensitiveData) {
        if (tracingDisabled) {
            return ModelTracing.DISABLED;
        }
        return includeSensitiveData ? ModelTracing.ENABLED : ModelTracing.ENABLED_WITHOUT_DATA;
    }

    /**
     * Same as {@link #modelTracing(boolean, boolean)} but reads the process-wide
     * switches: {@link #isTracingDisabled()} and
     * {@link SensitiveData#redacted()} (the JVM counterpart of the
     * {@code traceIncludeSensitiveData} run option).
     */
    public static ModelTracing modelTracing() {
        return modelTracing(isTracingDisabled(), !SensitiveData.redacted());
    }
}
