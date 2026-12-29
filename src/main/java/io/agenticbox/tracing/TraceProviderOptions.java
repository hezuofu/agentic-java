package io.agenticbox.tracing;

import java.util.function.Supplier;

/**
 * Mirrors {@code TraceProviderOptions} in
 * {@code packages/agentic/src/tracing/provider.ts}. Each generator is optional;
 * {@link TraceProvider} falls back to the default generator when a supplier is
 * {@code null}.
 */
public record TraceProviderOptions(Supplier<String> generateTraceId, Supplier<String> generateSpanId) {
    public static final TraceProviderOptions DEFAULT = new TraceProviderOptions(null, null);
}
