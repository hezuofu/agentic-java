package io.agenticbox.lifecycle;

/**
 * Event names of the overall-run lifecycle. Mirrors {@code RunHookEvents} in {@code lifecycle.ts}.
 *
 * <p>The run hooks carry the same names as {@link AgentHookEvents} but wider argument shapes,
 * because a run hook observes both sides of a handoff and the agent that produced an output:</p>
 *
 * <ul>
 *   <li>{@link #AGENT_START} &mdash; {@code (RunContext context, Agent agent, List<Model.Item> turnInput)}</li>
 *   <li>{@link #AGENT_END} &mdash; {@code (RunContext context, Agent agent, String output)}</li>
 *   <li>{@link #AGENT_HANDOFF} &mdash; {@code (RunContext context, Agent fromAgent, Agent toAgent)}</li>
 *   <li>{@link #AGENT_TOOL_START} &mdash; {@code (RunContext context, Agent agent, Tool tool, String toolCallId)}</li>
 *   <li>{@link #AGENT_TOOL_END} &mdash; {@code (RunContext context, Agent agent, Tool tool, String result, String toolCallId)}</li>
 * </ul>
 */
public final class RunHookEvents {

    public static final String AGENT_START = "agent_start";
    public static final String AGENT_END = "agent_end";
    public static final String AGENT_HANDOFF = "agent_handoff";
    public static final String AGENT_TOOL_START = "agent_tool_start";
    public static final String AGENT_TOOL_END = "agent_tool_end";

    private RunHookEvents() {}

    /** True for the five names this module defines. */
    public static boolean isRunHookEvent(String type) {
        return AGENT_START.equals(type)
                || AGENT_END.equals(type)
                || AGENT_HANDOFF.equals(type)
                || AGENT_TOOL_START.equals(type)
                || AGENT_TOOL_END.equals(type);
    }
}
