package io.agenticbox.sandbox.events;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Global sandbox event bus. Mirrors TS {@code addSandboxEventSink / clearSandboxEventSinks /
 * emitSandboxEvent}: every subscriber is notified, and a failing subscriber never blocks the others
 * nor propagates to the caller (TS uses {@code Promise.allSettled}).
 */
public final class SandboxEvents {
    private static final CopyOnWriteArrayList<SandboxEventSink> SINKS = new CopyOnWriteArrayList<>();

    private SandboxEvents() {}

    /** Registers a sink and returns a handle that removes it again. */
    public static Runnable addSink(SandboxEventSink sink) {
        if (sink == null) {
            throw new IllegalArgumentException("sink must not be null");
        }
        SINKS.add(sink);
        return () -> SINKS.remove(sink);
    }

    public static void clearSinks() {
        SINKS.clear();
    }

    public static int sinkCount() {
        return SINKS.size();
    }

    /** Emits to every registered sink; subscriber failures are swallowed. */
    public static void emit(SandboxEvent event) {
        if (event == null || SINKS.isEmpty()) {
            return;
        }
        for (SandboxEventSink sink : List.copyOf(SINKS)) {
            try {
                sink.accept(event);
            } catch (Exception ignored) {
                // A broken sink must not affect other sinks or the emitting operation.
            }
        }
    }
}
