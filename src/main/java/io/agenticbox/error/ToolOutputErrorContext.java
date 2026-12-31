package io.agenticbox.error;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Context from a function tool output that failed runtime validation. Mirrors
 * {@code ToolOutputErrorContext} in {@code errors.ts}.
 *
 * <p>{@code details} carries the tool-call details the TypeScript side shares with
 * {@code ToolInvocationErrorContext}; all fields are optional.</p>
 */
public record ToolOutputErrorContext(
        Agent.Context runContext, JsonNode output, Map<String, Object> details) {

    public ToolOutputErrorContext {
        details = details == null ? null : Map.copyOf(new LinkedHashMap<>(details));
    }

    public static ToolOutputErrorContext of(JsonNode output) {
        return new ToolOutputErrorContext(null, output, null);
    }
}
