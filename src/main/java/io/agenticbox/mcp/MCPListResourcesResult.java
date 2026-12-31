package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Collections;
import java.util.List;

/**
 * Result returned by {@code resources/list}, mirroring {@code MCPListResourcesResult} in
 * {@code src/mcp.ts}. Java's {@link MCPServer#listResources()} paginates internally, so this
 * record serves the raw single-page payload and callers that drive the cursor themselves.
 */
public record MCPListResourcesResult(List<MCPResource> resources, String nextCursor) {

    public MCPListResourcesResult {
        resources = resources == null ? List.of() : List.copyOf(resources);
    }

    public boolean hasMore() {
        return nextCursor != null && !nextCursor.isEmpty();
    }

    /** Reads a {@code resources/list} response body; malformed entries are skipped. */
    public static MCPListResourcesResult fromJson(JsonNode body) {
        return new MCPListResourcesResult(
                McpJson.objects(body, "resources", MCPListResourcesResult::resource),
                McpJson.text(body, "nextCursor"));
    }

    private static MCPResource resource(JsonNode node) {
        String uri = McpJson.text(node, "uri");
        if (uri == null) {
            // `uri` is the only required field, so an entry without it is not a resource.
            return null;
        }
        return new MCPResource(
                uri,
                McpJson.text(node, "name"),
                McpJson.text(node, "title"),
                McpJson.text(node, "description"),
                McpJson.text(node, "mimeType"),
                McpJson.longValue(node, "size"),
                McpJson.copy(node, "annotations"),
                Collections.emptyMap());
    }
}
