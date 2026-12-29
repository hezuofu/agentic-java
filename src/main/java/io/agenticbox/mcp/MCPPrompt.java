package io.agenticbox.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Minimal MCP prompt definition returned by {@code prompts/list}. */
public record MCPPrompt(String name, String title, String description, List<MCPPromptArgument> arguments,
                        Map<String, Object> meta) {
    public MCPPrompt {
        Objects.requireNonNull(name, "name");
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }

    public static MCPPrompt from(McpSchema.Prompt prompt) {
        Objects.requireNonNull(prompt, "prompt");
        List<MCPPromptArgument> args = prompt.arguments() == null ? List.of()
                : prompt.arguments().stream().map(MCPPromptArgument::from).toList();
        return new MCPPrompt(prompt.name(), prompt.title(), prompt.description(), args, prompt.meta());
    }
}
