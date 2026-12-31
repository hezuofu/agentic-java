package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Collections;
import java.util.List;

/**
 * Result returned by {@code resources/templates/list}, mirroring
 * {@code MCPListResourceTemplatesResult} in {@code src/mcp.ts}.
 */
public record MCPListResourceTemplatesResult(List<MCPResourceTemplate> resourceTemplates,
                                             String nextCursor) {

    public MCPListResourceTemplatesResult {
        resourceTemplates = resourceTemplates == null ? List.of() : List.copyOf(resourceTemplates);
    }

    public boolean hasMore() {
        return nextCursor != null && !nextCursor.isEmpty();
    }

    /** Reads a {@code resources/templates/list} response body; malformed entries are skipped. */
    public static MCPListResourceTemplatesResult fromJson(JsonNode body) {
        return new MCPListResourceTemplatesResult(
                McpJson.objects(body, "resourceTemplates", MCPListResourceTemplatesResult::template),
                McpJson.text(body, "nextCursor"));
    }

    private static MCPResourceTemplate template(JsonNode node) {
        String uriTemplate = McpJson.text(node, "uriTemplate");
        if (uriTemplate == null) {
            return null;
        }
        return new MCPResourceTemplate(
                uriTemplate,
                McpJson.text(node, "name"),
                McpJson.text(node, "title"),
                McpJson.text(node, "description"),
                McpJson.text(node, "mimeType"),
                McpJson.copy(node, "annotations"),
                Collections.emptyMap());
    }
}
