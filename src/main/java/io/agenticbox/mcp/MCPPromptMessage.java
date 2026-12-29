package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;

/** A single message returned by {@code prompts/get}. */
public record MCPPromptMessage(McpSchema.Role role, JsonNode content) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static MCPPromptMessage from(McpSchema.PromptMessage message) {
        return new MCPPromptMessage(message.role(), JSON.valueToTree(message.content()));
    }
}
