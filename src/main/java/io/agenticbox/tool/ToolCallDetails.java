package io.agenticbox.tool;

import io.agenticbox.Model;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Extra invocation context handed to a function tool, mirroring {@code ToolCallDetails} in
 * {@code tool.ts}.
 *
 * <p>The abort signal and the parent run config are carried as fields ({@code signal},
 * {@code parentRunConfig}); a caller driving a nested agent tool fills them in. The parsed-input
 * and invalid-output-failure callbacks remain internal run-loop plumbing and are not modelled —
 * the run loop invokes the handler directly instead of routing through a callback.</p>
 *
 * @param toolCall the provider function-call item that triggered the invocation, when the call
 *     came from a model turn
 * @param resumeState an opaque resume token supplied by the caller
 */
public record ToolCallDetails(Model.Item toolCall, String resumeState,
                              io.agenticbox.Cancellation signal,
                              io.agenticbox.Runner.Options parentRunConfig) {

    public static final ToolCallDetails NONE = new ToolCallDetails(null, null, null, null);

    public ToolCallDetails(Model.Item toolCall, String resumeState) {
        this(toolCall, resumeState, null, null);
    }

    public static ToolCallDetails of(Model.Item toolCall) {
        return new ToolCallDetails(toolCall, null, null, null);
    }

    public ToolCallDetails withResumeState(String state) {
        return new ToolCallDetails(toolCall, state, signal, parentRunConfig);
    }

    /** Attaches the run's abort signal, mirroring {@code ToolCallDetails.signal}. */
    public ToolCallDetails withSignal(io.agenticbox.Cancellation value) {
        return new ToolCallDetails(toolCall, resumeState, value, parentRunConfig);
    }

    /**
     * Attaches the parent runner config for a nested agent-tool run, mirroring
     * {@code ToolCallDetails.parentRunConfig}.
     */
    public ToolCallDetails withParentRunConfig(io.agenticbox.Runner.Options value) {
        return new ToolCallDetails(toolCall, resumeState, signal, value);
    }

    /** Returns an empty details object instead of {@code null}, so callers need no null branch. */
    public static ToolCallDetails orNone(ToolCallDetails details) {
        return details == null ? NONE : details;
    }

    public JsonNode toJson() {
        var node = JSON.createObjectNode();
        if (toolCall != null) node.set("toolCall", toolCall.data());
        if (resumeState != null) node.put("resumeState", resumeState);
        return node;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();
}
