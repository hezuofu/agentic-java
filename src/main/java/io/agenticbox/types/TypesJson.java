package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;

/**
 * Shared Jackson helpers for protocol item JSON serialization. Every method returns detached
 * (deep-copied) values so protocol items can never share mutable JSON with callers.
 */
final class TypesJson {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private TypesJson() {}

    static ObjectMapper mapper() {
        return MAPPER;
    }

    static ObjectNode object() {
        return MAPPER.createObjectNode();
    }

    static ArrayNode array() {
        return MAPPER.createArrayNode();
    }

    static JsonNode copy(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }

    /** Reads a required textual field; missing/null/non-text throws. */
    static String requireText(JsonNode node, String name) {
        String value = optText(node, name);
        if (value == null) {
            throw new IllegalArgumentException("Missing required field: " + name);
        }
        return value;
    }

    /** Reads an optional textual field; missing/null returns {@code null}; non-text throws. */
    static String optText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Field must be a string: " + name);
        }
        return value.textValue();
    }

    /** Reads an optional field verbatim (deep-copied); missing/null returns {@code null}. */
    static JsonNode optNode(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.deepCopy();
    }

    /** Puts an optional string; omitted when {@code null}. */
    static void putText(ObjectNode target, String name, String value) {
        if (value != null) {
            target.put(name, value);
        }
    }

    /** Puts an optional node; omitted when {@code null}. The value is deep-copied. */
    static void putNode(ObjectNode target, String name, JsonNode value) {
        if (value != null) {
            target.set(name, value.deepCopy());
        }
    }

    /** Validates an optional enum-valued string against {@code allowed}; returns it unchanged. */
    static String checkEnum(String value, String name, Set<String> allowed) {
        if (value != null && !allowed.contains(value)) {
            throw new IllegalArgumentException(
                    "Invalid value for " + name + ": " + value);
        }
        return value;
    }

    static void requireAllowed(String value, String name, Set<String> allowed) {
        if (value != null && !allowed.contains(value)) {
            throw new IllegalArgumentException(
                    "Invalid value for " + name + ": " + value);
        }
    }
}
