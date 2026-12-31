package io.agenticbox.run;

/**
 * A tool-call identity captured when an agent runs as a tool, mirroring
 * {@code AgentToolInvocation} in src/agentToolInvocation.ts.
 *
 * @param toolName      the public tool name that was invoked
 * @param toolCallId    the model-assigned call id, or {@code null}
 * @param toolArguments the raw JSON arguments string, or {@code null}
 */
public record AgentToolInvocation(String toolName, String toolCallId, String toolArguments) {
    public AgentToolInvocation {
        if (toolName == null) {
            throw new IllegalArgumentException("toolName is required");
        }
    }

    public AgentToolInvocation(String toolName) {
        this(toolName, null, null);
    }
}
