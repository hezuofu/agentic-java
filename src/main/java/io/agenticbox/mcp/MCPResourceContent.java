package io.agenticbox.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.Objects;

/**
 * A single resource content entry returned by {@code resources/read}. Mirrors
 * the {@code TextResourceContents} / {@code BlobResourceContents} variants of
 * the MCP protocol.
 */
public sealed interface MCPResourceContent permits TextResourceContent, BlobResourceContent {
    String uri();

    String mimeType();

    Map<String, Object> meta();

    static MCPResourceContent from(McpSchema.ResourceContents contents) {
        Objects.requireNonNull(contents, "contents");
        if (contents instanceof McpSchema.TextResourceContents text) {
            return new TextResourceContent(text.uri(), text.mimeType(), text.text(), text.meta());
        }
        if (contents instanceof McpSchema.BlobResourceContents blob) {
            return new BlobResourceContent(blob.uri(), blob.mimeType(), blob.blob(), blob.meta());
        }
        throw new IllegalArgumentException("Unsupported MCP resource contents: " + contents.getClass().getName());
    }
}
