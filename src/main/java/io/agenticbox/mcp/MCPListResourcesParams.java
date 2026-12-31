package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Minimal params accepted by MCP resource-listing methods, mirroring
 * {@code MCPListResourcesParams} in {@code src/mcp.ts}.
 *
 * <p>TypeScript keeps an open index signature so a caller may pass provider-specific fields
 * alongside {@code cursor}. The port keeps those in {@link #extra()} and re-emits them from
 * {@link #toJson()} so nothing is silently dropped on the way to the server.</p>
 */
public record MCPListResourcesParams(String cursor, Map<String, Object> extra) {

    /** No cursor and no extra fields. */
    public static final MCPListResourcesParams EMPTY =
            new MCPListResourcesParams(null, Map.of());

    public MCPListResourcesParams {
        extra = extra == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(extra));
    }

    /** Params carrying only a cursor. */
    public static MCPListResourcesParams of(String cursor) {
        return new MCPListResourcesParams(cursor, Map.of());
    }

    /** Params carrying a cursor and provider-specific fields. */
    public static MCPListResourcesParams of(String cursor, Map<String, Object> extra) {
        return new MCPListResourcesParams(cursor, extra);
    }

    public boolean hasCursor() {
        return cursor != null && !cursor.isEmpty();
    }

    /** The JSON payload sent to the server; omits absent fields. */
    public JsonNode toJson() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        if (cursor != null) {
            node.put("cursor", cursor);
        }
        extra.forEach((key, value) -> {
            if (key == null || "cursor".equals(key)) {
                return;
            }
            node.set(key, JsonNodeFactory.instance.pojoNode(value));
        });
        return node;
    }
}
