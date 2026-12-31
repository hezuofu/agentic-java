package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Context supplied to an MCP tool custom-data extractor. Mirrors {@code MCPToolCustomDataContext}
 * in {@code mcpUtil.ts}.
 *
 * <p>The optional result fields ({@code resultMeta}, {@code structuredContent}, {@code isError})
 * are null when the MCP tool result did not carry them, matching the {@code undefined} case in
 * TypeScript.</p>
 */
public record MCPToolCustomDataContext(
        io.agenticbox.Agent.Context runContext,
        String serverName,
        String toolName,
        String toolDisplayName,
        Map<String, Object> arguments,
        Map<String, Object> resultMeta,
        Map<String, Object> structuredContent,
        Boolean isError,
        JsonNode toolOutput) {

    public MCPToolCustomDataContext {
        if (runContext == null) {
            throw new IllegalArgumentException("MCP tool custom data context requires a run context");
        }
        arguments = detach(arguments);
        resultMeta = detach(resultMeta);
        structuredContent = detach(structuredContent);
    }

    private static Map<String, Object> detach(Map<String, Object> value) {
        return value == null ? null : Map.copyOf(new LinkedHashMap<>(value));
    }
}
