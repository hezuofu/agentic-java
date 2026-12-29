package io.agenticbox.tracing;

import java.util.function.Supplier;

/**
 * Storage for ambient trace context, mirroring {@code TracingContextStorage} in
 * {@code packages/agentic/src/tracing/context.ts}. The default implementation is
 * thread-local ({@link #threadLocal()}), which keeps trace/span state scoped to
 * the current thread and restores the previous store when a {@code run} callback
 * completes.
 */
public interface TracingContextStorage<T> {
    /** Runs the callback with the given store as the active context. */
    <R> R run(T store, Supplier<R> callback);

    /** Returns the active store, if one exists. */
    T getStore();

    /** Replaces the active store. A {@code null} store clears the current scope. */
    void enterWith(T store);

    /** Default thread-local implementation. */
    static <T> TracingContextStorage<T> threadLocal() {
        return new TracingContextStorage<T>() {
            private final ThreadLocal<T> current = new ThreadLocal<>();

            @Override public <R> R run(T store, Supplier<R> callback) {
                T previous = current.get();
                current.set(store);
                try {
                    return callback.get();
                } finally {
                    if (previous == null) {
                        current.remove();
                    } else {
                        current.set(previous);
                    }
                }
            }

            @Override public T getStore() {
                return current.get();
            }

            @Override public void enterWith(T store) {
                current.set(store);
            }
        };
    }
}
