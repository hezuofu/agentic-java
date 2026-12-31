package io.agenticbox.lifecycle;

/**
 * Event names of the per-agent lifecycle. Mirrors {@code AgentHookEvents} in {@code lifecycle.ts}.
 *
 * <p>TypeScript expresses each event as a tuple type; Java has no tuple types, so the argument
 * shapes are documented per event and {@link AgentHooks} emits plain {@code Object[]} args in that
 * documented order.</p>
 *
 * <ul>
 *   <li>{@link #AGENT_START} &mdash; {@code (RunContext context, Agent agent, List<Model.Item> turnInput)}</li>
 *   <li>{@link #AGENT_END} &mdash; {@code (RunContext context, String output)}</li>
 *   <li>{@link #AGENT_HANDOFF} &mdash; {@code (RunContext context, Agent nextAgent)}</li>
 *   <li>{@link #AGENT_TOOL_START} &mdash; {@code (RunContext context, Tool tool, String toolCallId)}</li>
 *   <li>{@link #AGENT_TOOL_END} &mdash; {@code (RunContext context, Tool tool, String result, String toolCallId)}</li>
 * </ul>
 */
public final class AgentHookEvents {

    public static final String AGENT_START = "agent_start";
    public static final String AGENT_END = "agent_end";
    public static final String AGENT_HANDOFF = "agent_handoff";
    public static final String AGENT_TOOL_START = "agent_tool_start";
    public static final String AGENT_TOOL_END = "agent_tool_end";

    private AgentHookEvents() {}

    /** True for the five names this module defines. */
    public static boolean isAgentHookEvent(String type) {
        return AGENT_START.equals(type)
                || AGENT_END.equals(type)
                || AGENT_HANDOFF.equals(type)
                || AGENT_TOOL_START.equals(type)
                || AGENT_TOOL_END.equals(type);
    }
}
