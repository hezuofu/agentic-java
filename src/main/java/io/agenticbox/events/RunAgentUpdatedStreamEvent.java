package io.agenticbox.events;

/**
 * A streaming event announcing that the run switched to another agent. Mirrors
 * {@code RunAgentUpdatedStreamEvent}.
 *
 * @param agent the agent the run moved to
 */
public record RunAgentUpdatedStreamEvent(io.agenticbox.Agent agent) implements RunStreamEvent {

    @Override
    public String type() {
        return "agent_updated_stream_event";
    }
}
