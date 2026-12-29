package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.Objects;

/**
 * Minimal MCP resource template definition from
 * {@code resources/templates/list}.
 */
public record MCPResourceTemplate(String uriTemplate, String name, String title, String description,
                                  String mimeType, JsonNode annotations, Map<String, Object> meta) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public MCPResourceTemplate {
        Objects.requireNonNull(uriTemplate, "uriTemplate");
    }

    public static MCPResourceTemplate from(McpSchema.ResourceTemplate template) {
        Objects.requireNonNull(template, "template");
        return new MCPResourceTemplate(template.uriTemplate(), template.name(), template.title(),
                template.description(), template.mimeType(),
                template.annotations() == null ? null : JSON.valueToTree(template.annotations()),
                template.meta());
    }
}
