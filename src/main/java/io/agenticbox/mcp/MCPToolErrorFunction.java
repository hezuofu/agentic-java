package io.agenticbox.mcp;

import io.agenticbox.Agent;

/** Converts an MCP invocation failure into model-visible text. */
@FunctionalInterface
public interface MCPToolErrorFunction {
    String recover(Args args) throws Exception;

    record Args(Agent.Context context, Exception error) {
        public Args {
            if (error == null) {
                throw new IllegalArgumentException("MCP tool error is required");
            }
        }
    }
}
