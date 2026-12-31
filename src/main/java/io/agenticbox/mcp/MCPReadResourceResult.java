package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Result returned by {@code resources/read}, mirroring {@code MCPReadResourceResult} in
 * {@code src/mcp.ts}.
 *
 * <p>Content entries decode into {@link TextResourceContent} or {@link BlobResourceContent};
 * entries carrying neither {@code text} nor {@code blob} are skipped rather than guessed at.</p>
 */
public record MCPReadResourceResult(List<MCPResourceContent> contents) {

    public MCPReadResourceResult {
        contents = contents == null ? List.of() : List.copyOf(contents);
    }

    public static MCPReadResourceResult of(Collection<? extends MCPResourceContent> contents) {
        return new MCPReadResourceResult(contents == null ? null : List.copyOf(contents));
    }

    /** Reads a {@code resources/read} response body. */
    public static MCPReadResourceResult fromJson(JsonNode body) {
        return new MCPReadResourceResult(
                McpJson.objects(body, "contents", MCPReadResourceResult::content));
    }

    /** Returns the text contents only, in server order. */
    public List<TextResourceContent> textContents() {
        return contents.stream()
                .filter(TextResourceContent.class::isInstance)
                .map(TextResourceContent.class::cast)
                .toList();
    }

    private static MCPResourceContent content(JsonNode node) {
        String uri = McpJson.text(node, "uri");
        if (uri == null) {
            return null;
        }
        String mimeType = McpJson.text(node, "mimeType");
        JsonNode text = node.get("text");
        if (text != null && text.isTextual()) {
            return new TextResourceContent(uri, mimeType, text.asText(), meta(node));
        }
        JsonNode blob = node.get("blob");
        if (blob != null && blob.isTextual()) {
            return new BlobResourceContent(uri, mimeType, blob.asText(), meta(node));
        }
        return null;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static Map<String, Object> meta(JsonNode node) {
        JsonNode meta = node.get("_meta");
        if (meta == null || !meta.isObject()) {
            return Collections.emptyMap();
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> result = JSON.convertValue(meta, LinkedHashMap.class);
        return Collections.unmodifiableMap(result);
    }
}
