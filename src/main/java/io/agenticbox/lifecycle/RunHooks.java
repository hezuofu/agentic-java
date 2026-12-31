package io.agenticbox.lifecycle;

import io.agenticbox.utils.EventEmitterDelegate;
import io.agenticbox.utils.InMemoryEventEmitter;

/**
 * The run-wide lifecycle emitter every runner inherits. Mirrors {@code RunHooks}, which extends
 * {@code EventEmitterDelegate} over {@code RunHookEvents}.
 *
 * <p>Argument shapes are documented on {@link RunHookEvents}; listeners receive them as
 * {@code Object[]}.</p>
 */
public class RunHooks extends EventEmitterDelegate {

    private final InMemoryEventEmitter emitter;

    public RunHooks() {
        this(new InMemoryEventEmitter());
    }

    public RunHooks(InMemoryEventEmitter emitter) {
        this.emitter = emitter == null ? new InMemoryEventEmitter() : emitter;
    }

    @Override
    protected EventEmitter eventEmitter() {
        return emitter;
    }

    /** Registers an {@code agent_start} listener. */
    public RunHooks onAgentStart(java.util.function.Consumer<Object[]> listener) {
        on(RunHookEvents.AGENT_START, listener);
        return this;
    }

    /** Registers an {@code agent_end} listener. */
    public RunHooks onAgentEnd(java.util.function.Consumer<Object[]> listener) {
        on(RunHookEvents.AGENT_END, listener);
        return this;
    }

    /** Registers an {@code agent_handoff} listener. */
    public RunHooks onAgentHandoff(java.util.function.Consumer<Object[]> listener) {
        on(RunHookEvents.AGENT_HANDOFF, listener);
        return this;
    }

    /** Registers an {@code agent_tool_start} listener. */
    public RunHooks onAgentToolStart(java.util.function.Consumer<Object[]> listener) {
        on(RunHookEvents.AGENT_TOOL_START, listener);
        return this;
    }

    /** Registers an {@code agent_tool_end} listener. */
    public RunHooks onAgentToolEnd(java.util.function.Consumer<Object[]> listener) {
        on(RunHookEvents.AGENT_TOOL_END, listener);
        return this;
    }

    /** Emits {@code agent_start}. */
    public boolean emitAgentStart(Object... args) {
        return emit(RunHookEvents.AGENT_START, args);
    }

    /** Emits {@code agent_end}. */
    public boolean emitAgentEnd(Object... args) {
        return emit(RunHookEvents.AGENT_END, args);
    }

    /** Emits {@code agent_handoff}. */
    public boolean emitAgentHandoff(Object... args) {
        return emit(RunHookEvents.AGENT_HANDOFF, args);
    }

    /** Emits {@code agent_tool_start}. */
    public boolean emitAgentToolStart(Object... args) {
        return emit(RunHookEvents.AGENT_TOOL_START, args);
    }

    /** Emits {@code agent_tool_end}. */
    public boolean emitAgentToolEnd(Object... args) {
        return emit(RunHookEvents.AGENT_TOOL_END, args);
    }
}
