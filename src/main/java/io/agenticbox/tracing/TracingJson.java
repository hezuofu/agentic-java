package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Shared Jackson helpers for the tracing package. */
public final class TracingJson {
    public static final ObjectMapper MAPPER = new ObjectMapper();

    private TracingJson() {}

    public static ObjectNode obj() {
        return MAPPER.createObjectNode();
    }

    public static JsonNode tree(Object value) {
        return MAPPER.valueToTree(value);
    }

    /** Adds a value only when it is non-null and not a JSON null. */
    public static ObjectNode putIfNotNull(ObjectNode node, String key, JsonNode value) {
        if (value != null && !value.isNull()) {
            node.set(key, value);
        }
        return node;
    }
}
