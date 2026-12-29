package io.agenticbox.mcp;

/** Determines whether an advertised MCP tool is exposed to the current agent. */
@FunctionalInterface
public interface MCPToolFilterCallable {
    boolean filter(MCPToolFilterContext context, MCPTool tool) throws Exception;
}
