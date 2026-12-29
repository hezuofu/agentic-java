package io.agenticbox.tracing;

import java.util.List;

/**
 * Exports traces and spans (e.g. to the console or a backend), mirroring
 * {@code TracingExporter} in {@code packages/agentic/src/tracing/processor.ts}.
 */
public interface TracingExporter {
    /** Exports the given traces and spans. */
    void export(List<?> items);

    /** Export overload that carries an abort signal. Default delegates to {@link #export(List)}. */
    default void export(List<?> items, boolean aborted) {
        export(items);
    }
}
