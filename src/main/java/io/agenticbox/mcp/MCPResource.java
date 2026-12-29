package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.Objects;

/**
 * Minimal MCP resource definition (the {@code resources/list} and
 * {@code resources/templates/list} surface).
 */
public record MCPResource(String uri, String name, String title, String description, String mimeType,
                          Long size, JsonNode annotations, Map<String, Object> meta) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public MCPResource {
        Objects.requireNonNull(uri, "uri");
    }

    public static MCPResource from(McpSchema.Resource resource) {
        Objects.requireNonNull(resource, "resource");
        return new MCPResource(resource.uri(), resource.name(), resource.title(), resource.description(),
                resource.mimeType(), resource.size(),
                resource.annotations() == null ? null : JSON.valueToTree(resource.annotations()),
                resource.meta());
    }
}
