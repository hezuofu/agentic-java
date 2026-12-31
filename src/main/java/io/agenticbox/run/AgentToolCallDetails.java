package io.agenticbox.run;

import io.agenticbox.Model;

/**
 * The details object handed to a tool invocation, mirroring the shape the
 * TypeScript runtime attaches {@code parentRunConfig} to (see
 * {@code src/agentToolRunConfig.ts}).
 *
 * <p>This exists so callers building details manually can still carry a parent
 * run config: {@link AgentToolRunConfig#getAgentToolParentRunConfigFromDetails}
 * falls back to {@link #parentRunConfig()} when the attachment registry has no
 * entry for the instance.
 *
 * @param toolCall        the model tool-call item being executed
 * @param resumeState     opaque serialized resume state, or {@code null}
 * @param parentRunConfig the parent run configuration to inherit from, or {@code null}
 */
public record AgentToolCallDetails(Model.Item toolCall, String resumeState, PartialRunConfig parentRunConfig) {
    public AgentToolCallDetails(Model.Item toolCall) {
        this(toolCall, null, null);
    }
}
