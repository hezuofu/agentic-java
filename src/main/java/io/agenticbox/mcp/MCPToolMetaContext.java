package io.agenticbox.mcp;

import io.agenticbox.Agent;
import java.util.Map;

/** Input to an {@link MCPToolMetaResolver}. */
public record MCPToolMetaContext(Agent.Context runContext, String serverName,
                                 String toolName, Map<String, Object> arguments) {
    public MCPToolMetaContext {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
    }
}
