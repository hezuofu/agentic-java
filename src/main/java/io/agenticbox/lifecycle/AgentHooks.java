package io.agenticbox.lifecycle;

import io.agenticbox.utils.EventEmitterDelegate;
import io.agenticbox.utils.InMemoryEventEmitter;

/**
 * The per-agent lifecycle emitter every agent inherits. Mirrors {@code AgentHooks}, which extends
 * {@code EventEmitterDelegate} over {@code AgentHookEvents}.
 *
 * <p>Listeners receive the event arguments as {@code Object[]} in the order documented on
 * {@link AgentHookEvents}. The typed helpers below forward to the emitter without changing that
 * shape.</p>
 */
public class AgentHooks extends EventEmitterDelegate {

    private final InMemoryEventEmitter emitter;

    public AgentHooks() {
        this(new InMemoryEventEmitter());
    }

    public AgentHooks(InMemoryEventEmitter emitter) {
        this.emitter = emitter == null ? new InMemoryEventEmitter() : emitter;
    }

    @Override
    protected EventEmitter eventEmitter() {
        return emitter;
    }

    /** Registers an {@code agent_start} listener. */
    public AgentHooks onAgentStart(java.util.function.Consumer<Object[]> listener) {
        on(AgentHookEvents.AGENT_START, listener);
        return this;
    }

    /** Registers an {@code agent_end} listener. */
    public AgentHooks onAgentEnd(java.util.function.Consumer<Object[]> listener) {
        on(AgentHookEvents.AGENT_END, listener);
        return this;
    }

    /** Registers an {@code agent_handoff} listener. */
    public AgentHooks onAgentHandoff(java.util.function.Consumer<Object[]> listener) {
        on(AgentHookEvents.AGENT_HANDOFF, listener);
        return this;
    }

    /** Registers an {@code agent_tool_start} listener. */
    public AgentHooks onAgentToolStart(java.util.function.Consumer<Object[]> listener) {
        on(AgentHookEvents.AGENT_TOOL_START, listener);
        return this;
    }

    /** Registers an {@code agent_tool_end} listener. */
    public AgentHooks onAgentToolEnd(java.util.function.Consumer<Object[]> listener) {
        on(AgentHookEvents.AGENT_TOOL_END, listener);
        return this;
    }

    /** Emits {@code agent_start}. */
    public boolean emitAgentStart(Object... args) {
        return emit(AgentHookEvents.AGENT_START, args);
    }

    /** Emits {@code agent_end}. */
    public boolean emitAgentEnd(Object... args) {
        return emit(AgentHookEvents.AGENT_END, args);
    }

    /** Emits {@code agent_handoff}. */
    public boolean emitAgentHandoff(Object... args) {
        return emit(AgentHookEvents.AGENT_HANDOFF, args);
    }

    /** Emits {@code agent_tool_start}. */
    public boolean emitAgentToolStart(Object... args) {
        return emit(AgentHookEvents.AGENT_TOOL_START, args);
    }

    /** Emits {@code agent_tool_end}. */
    public boolean emitAgentToolEnd(Object... args) {
        return emit(AgentHookEvents.AGENT_TOOL_END, args);
    }
}
