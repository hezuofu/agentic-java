package io.agenticbox.tool;

import io.agenticbox.Agent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import java.util.Objects;

/**
 * Arguments for a direct function-tool invocation, mirroring {@code FunctionToolInvocationArgs}
 * in {@code tool.ts}.
 *
 * <p>{@code input} is typed loosely on purpose: TypeScript types it as the tool's parameter type
 * (a string when the tool declares no parameters), and the Java handler receives the raw JSON
 * value either way.</p>
 */
public record FunctionToolInvocation(Agent.Tool tool, Agent.Context runContext, JsonNode input,
                                     ToolCallDetails details) {

    public FunctionToolInvocation {
        Objects.requireNonNull(tool, "tool");
        Objects.requireNonNull(runContext, "runContext");
        if (input == null) input = NullNode.getInstance();
    }

    public static FunctionToolInvocation of(Agent.Tool tool, Agent.Context runContext,
                                            JsonNode input) {
        return new FunctionToolInvocation(tool, runContext, input, null);
    }

    public FunctionToolInvocation withDetails(ToolCallDetails details) {
        return new FunctionToolInvocation(tool, runContext, input, details);
    }
}
