package io.agenticbox.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;

/** Result returned by {@code prompts/get}. */
public record GetPromptResult(String description, List<MCPPromptMessage> messages, Map<String, Object> meta) {
    public GetPromptResult {
        messages = messages == null ? List.of() : List.copyOf(messages);
    }

    public static GetPromptResult from(McpSchema.GetPromptResult result) {
        List<MCPPromptMessage> messages = result.messages() == null ? List.of()
                : result.messages().stream().map(MCPPromptMessage::from).toList();
        return new GetPromptResult(result.description(), messages, result.meta());
    }
}
