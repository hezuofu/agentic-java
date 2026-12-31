package io.agenticbox.sandbox.events;

/** Receives one serialized JSONL line. Mirrors TS {@code SandboxJsonlEventWriter}. */
@FunctionalInterface
public interface SandboxJsonlEventWriter {
    void write(String line) throws Exception;
}
