package io.agenticbox.tracing;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Ambient trace context, mirroring {@code packages/agentic/src/tracing/context.ts}.
 *
 * <p>Uses a pluggable {@link TracingContextStorage}; the default is thread-local.
 * This port is synchronous and does not defer trace end for streamed run
 * results the way the TS SDK does for {@code StreamedRunResult}.</p>
 */
public final class TracingContext {
    private static TracingContextStorage<ContextState> storage = TracingContextStorage.threadLocal();

    /** Internal mutable context state. */
    public static final class ContextState {
        public Trace trace;
        public Span<?> span;
        public Span<?> previousSpan;
        public boolean active;

        public ContextState() {
        }

        public ContextState(Trace trace, Span<?> span, Span<?> previousSpan, boolean active) {
            this.trace = trace;
            this.span = span;
            this.previousSpan = previousSpan;
            this.active = active;
        }
    }

    /** Public immutable snapshot of the current trace context. */
    public record TraceContextSnapshot(Trace trace, Span<?> span) {
        public TraceContextSnapshot {
            if (trace == null) {
                throw new IllegalArgumentException("trace is required");
            }
        }
    }

    private TracingContext() {
    }

    /** Replaces the context storage implementation; pass {@code null} to restore the default. */
    public static void setTracingContextStorage(TracingContextStorage<ContextState> custom) {
        storage = custom != null ? custom : TracingContextStorage.threadLocal();
    }

    public static TracingContextStorage<ContextState> getStorage() {
        return storage;
    }

    private static ContextState getActiveContext() {
        ContextState store = storage.getStore();
        if (store != null && store.active) {
            return store;
        }
        return null;
    }

    public static Trace getCurrentTrace() {
        ContextState context = getActiveContext();
        return context != null ? context.trace : null;
    }

    public static Span<?> getCurrentSpan() {
        ContextState context = getActiveContext();
        return context != null ? context.span : null;
    }

    public static TraceContextSnapshot getCurrentTraceContext() {
        ContextState context = getActiveContext();
        if (context == null || context.trace == null) {
            return null;
        }
        return new TraceContextSnapshot(context.trace, context.span);
    }

    /** Runs a callback with a previously captured trace context. Pass {@code null} to clear context. */
    public static <T> T withTraceContext(TraceContextSnapshot context, Supplier<T> callback) {
        if (context == null) {
            return storage.run(new ContextState(null, null, null, false), callback);
        }
        Span<?> previousSpan = context.span() != null ? context.span().previousSpan() : null;
        return storage.run(new ContextState(context.trace(), context.span(), previousSpan, true), callback);
    }

    /** Creates a trace and runs the callback within its lifecycle. */
    public static <T> T withTrace(String name, Function<Trace, T> callback) {
        return withTrace(name, callback, new TraceOptions(null, name, null, null, null, null));
    }

    public static <T> T withTrace(String name, Function<Trace, T> callback, TraceOptions options) {
        TraceOptions resolved = options != null ? options : new TraceOptions(null, name, null, null, null, null);
        Trace newTrace = Tracing.getGlobalTraceProvider().createTrace(resolved);
        ContextState context = new ContextState(newTrace, null, null, true);
        ContextState previous = storage.getStore();
        return storage.run(context, () -> wrapFunctionWithTraceLifecycle(callback, context, previous));
    }

    /**
     * Runs the callback inside an already created trace, mirroring {@code withTrace(trace, fn)}:
     * a resumed run adopts the trace stored in its checkpoint so all of its spans share one trace.
     */
    public static <T> T withTrace(Trace trace, Function<Trace, T> callback) {
        java.util.Objects.requireNonNull(trace, "trace");
        ContextState context = new ContextState(trace, null, null, true);
        ContextState previous = storage.getStore();
        return storage.run(context, () -> wrapFunctionWithTraceLifecycle(callback, context, previous));
    }

    /** Runs the callback with the existing active trace, or creates a new one. */
    public static <T> T getOrCreateTrace(Supplier<T> callback, TraceOptions options) {
        Trace currentTrace = getCurrentTrace();
        if (currentTrace != null) {
            return callback.get();
        }
        Trace newTrace = Tracing.getGlobalTraceProvider().createTrace(options);
        ContextState context = new ContextState(newTrace, null, null, true);
        ContextState previous = storage.getStore();
        return storage.run(context, () -> wrapFunctionWithTraceLifecycle(trace -> callback.get(), context, previous));
    }

    private static <T> T wrapFunctionWithTraceLifecycle(
            Function<Trace, T> callback, ContextState currentContext, ContextState previous) {
        Trace trace = getCurrentTrace();
        if (trace == null) {
            throw new IllegalStateException("No trace found");
        }
        boolean cleanupDeferred = false;
        try {
            trace.start();
            T result;
            try {
                result = callback.apply(trace);
            } catch (RuntimeException error) {
                try {
                    trace.end();
                } catch (RuntimeException ignored) {
                    // Keep the workflow error even if a custom trace processor fails.
                }
                throw error;
            }
            trace.end();
            return result;
        } finally {
            if (!cleanupDeferred) {
                cleanupContext(currentContext, previous);
            }
        }
    }

    private static void cleanupContext(ContextState currentContext, ContextState previous) {
        currentContext.active = false;
        currentContext.trace = null;
        currentContext.span = null;
        currentContext.previousSpan = null;
        storage.enterWith(previous);
    }

    public static void setCurrentSpan(Span<?> span) {
        ContextState context = getActiveContext();
        if (context == null) {
            throw new IllegalStateException("No existing trace found");
        }
        if (context.span != null) {
            context.span.previousSpan(context.previousSpan);
            context.previousSpan = context.span;
        }
        span.previousSpan(context.span != null ? context.span : context.previousSpan);
        context.span = span;
        storage.enterWith(context);
    }

    public static void resetCurrentSpan() {
        ContextState context = getActiveContext();
        if (context != null) {
            context.span = context.previousSpan;
            context.previousSpan = context.previousSpan != null ? context.previousSpan.previousSpan() : null;
            storage.enterWith(context);
        }
    }

    public static void addErrorToCurrentSpan(SpanError spanError) {
        Span<?> currentSpan = getCurrentSpan();
        if (currentSpan != null) {
            currentSpan.setError(spanError);
        }
    }

    public static ContextState cloneCurrentContext(ContextState context) {
        if (context == null) {
            return null;
        }
        return new ContextState(
                context.trace != null ? context.trace.clone() : null,
                context.span != null ? context.span.clone() : null,
                context.previousSpan != null ? context.previousSpan.clone() : null,
                context.active);
    }

    /** Runs the callback with a cloned span/trace context so the previous span is correctly reset. */
    public static <T> T withNewSpanContext(Supplier<T> callback) {
        ContextState currentContext = getActiveContext();
        if (currentContext == null) {
            return callback.get();
        }
        ContextState copy = cloneCurrentContext(currentContext);
        return storage.run(copy, callback);
    }
}
