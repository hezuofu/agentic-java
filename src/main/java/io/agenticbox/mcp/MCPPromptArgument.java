package io.agenticbox.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import java.util.Objects;

/** An argument definition declared by an MCP prompt. */
public record MCPPromptArgument(String name, String title, String description, Boolean required) {
    public MCPPromptArgument {
        Objects.requireNonNull(name, "name");
    }

    public static MCPPromptArgument from(McpSchema.PromptArgument argument) {
        Objects.requireNonNull(argument, "argument");
        return new MCPPromptArgument(argument.name(), argument.title(), argument.description(), argument.required());
    }
}
