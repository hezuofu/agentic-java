package io.agenticbox.error;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;

/**
 * Context from a tool invocation that failed on its input. Mirrors
 * {@code ToolInvocationErrorContext} in {@code errors.ts}.
 *
 * <p>All fields are optional; {@code details} mirrors the tool-call details the TypeScript side
 * carries ({@code toolCall}, {@code resumeState}, {@code signal}) as separate record components
 * since the JVM represents the abort signal as a {@link io.agenticbox.Cancellation}.</p>
 */
public record ToolInvocationErrorContext(
        Agent.Context runContext, String input, JsonNode toolCall, String resumeState,
        io.agenticbox.Cancellation signal) {

    public ToolInvocationErrorContext {
        toolCall = toolCall == null ? null : toolCall.deepCopy();
    }

    public static ToolInvocationErrorContext of(String input) {
        return new ToolInvocationErrorContext(null, input, null, null, null);
    }
}
