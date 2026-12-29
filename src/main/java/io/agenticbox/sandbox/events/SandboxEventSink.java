package io.agenticbox.sandbox.events;

/** Receiver for sandbox operation events. Mirrors TS {@code SandboxEventSink}. */
@FunctionalInterface
public interface SandboxEventSink {
    void accept(SandboxEvent event) throws Exception;
}
