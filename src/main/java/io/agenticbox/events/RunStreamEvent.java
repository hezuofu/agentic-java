package io.agenticbox.events;

/** A streaming event from an agent run. Mirrors the {@code RunStreamEvent} union in {@code events.ts}. */
public sealed interface RunStreamEvent
        permits RunRawModelStreamEvent, RunItemStreamEvent, RunAgentUpdatedStreamEvent {

    /** The wire discriminator carried by the TypeScript event classes. */
    String type();
}
