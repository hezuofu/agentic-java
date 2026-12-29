package io.agenticbox.mcp;

import io.agenticbox.Agent;

/** Context supplied to a callable MCP tool filter. */
public record MCPToolFilterContext(Agent.Context runContext, Agent agent, String serverName) {
    public MCPToolFilterContext {
        if (runContext == null || agent == null) {
            throw new IllegalArgumentException("Callable filter context requires runContext and agent");
        }
    }
}
