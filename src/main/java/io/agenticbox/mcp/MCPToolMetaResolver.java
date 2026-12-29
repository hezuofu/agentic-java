package io.agenticbox.mcp;

import java.util.Map;

/** Resolves request metadata sent in the MCP {@code _meta} field for a tool call. */
@FunctionalInterface
public interface MCPToolMetaResolver {
    Map<String, Object> resolve(MCPToolMetaContext context) throws Exception;
}
