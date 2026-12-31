package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Null-safe readers shared by the MCP resource payload records. */
final class McpJson {
    private McpJson() {}

    /** A non-empty textual field, or {@code null} (the TypeScript value is {@code undefined}). */
    static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isTextual() && !value.asText().isEmpty() ? value.asText() : null;
    }

    /**
     * Maps every object entry of {@code field}, dropping non-objects and entries the mapper
     * rejects with a {@code null} result, so one malformed server payload cannot fail a page.
     */
    static <T> List<T> objects(JsonNode body, String field, Function<JsonNode, T> mapper) {
        if (body == null || !body.isObject()) {
            return List.of();
        }
        JsonNode array = body.get(field);
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<T> result = new ArrayList<>();
        for (JsonNode entry : array) {
            if (entry == null || !entry.isObject()) {
                continue;
            }
            T mapped = mapper.apply(entry);
            if (mapped != null) {
                result.add(mapped);
            }
        }
        return List.copyOf(result);
    }

    static Long longValue(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isNumber() ? value.asLong() : null;
    }

    static JsonNode copy(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.deepCopy();
    }
}
