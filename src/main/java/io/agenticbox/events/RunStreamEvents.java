package io.agenticbox.events;

/**
 * Run stream events, mirroring {@code src/events.ts}.
 *
 * <p>The TypeScript module exports three event classes and the {@code RunStreamEvent} union; the
 * JVM port keeps them as separate top-level types so the union can be a sealed interface:</p>
 *
 * <ul>
 *   <li>{@link RunRawModelStreamEvent} &mdash; a raw model stream event plus its provider source</li>
 *   <li>{@link RunItemStreamEvent} &mdash; a run item and the {@link RunItemStreamEventName} it fired under</li>
 *   <li>{@link RunAgentUpdatedStreamEvent} &mdash; the run switched to another agent</li>
 *   <li>{@link RunStreamEvent} &mdash; the sealed union of the three</li>
 * </ul>
 */
public final class RunStreamEvents {

    private RunStreamEvents() {}
}
