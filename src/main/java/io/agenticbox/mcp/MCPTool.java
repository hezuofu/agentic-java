package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Objects;

/**
 * Minimal MCP tool definition used by the agentic runtime. Carries the
 * server-side tool name, description, input/output schemas, and annotations as
 * JSON values so the rest of the runtime does not depend on SDK records.
 */
public record MCPTool(String name, String title, String description, JsonNode inputSchema,
                      JsonNode outputSchema, JsonNode annotations) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public MCPTool {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(inputSchema, "inputSchema");
    }

    public static MCPTool from(McpSchema.Tool tool) {
        Objects.requireNonNull(tool, "tool");
        return new MCPTool(
                tool.name(),
                tool.title(),
                Objects.toString(tool.description(), ""),
                JSON.valueToTree(tool.inputSchema()),
                JSON.valueToTree(tool.outputSchema()),
                tool.annotations() == null ? null : JSON.valueToTree(tool.annotations()));
    }
}
