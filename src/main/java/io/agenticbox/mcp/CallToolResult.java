package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;

/**
 * Full serializable MCP tool-call result: the content array, {@code isError},
 * {@code structuredContent} (NullNode when absent), and {@code _meta}.
 */
public record CallToolResult(JsonNode content, boolean isError, JsonNode structuredContent,
                             Map<String, Object> meta) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static CallToolResult from(McpSchema.CallToolResult result) {
        return new CallToolResult(
                JSON.valueToTree(result.content()),
                Boolean.TRUE.equals(result.isError()),
                JSON.valueToTree(result.structuredContent()),
                result.meta());
    }
}
