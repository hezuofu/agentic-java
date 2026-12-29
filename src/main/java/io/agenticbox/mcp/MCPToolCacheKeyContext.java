package io.agenticbox.mcp;

import io.agenticbox.Agent;

/** Inputs available to a custom MCP discovery-cache key generator. */
public record MCPToolCacheKeyContext(
        MCPServer server, Agent.Context runContext, Agent agent) {
}
