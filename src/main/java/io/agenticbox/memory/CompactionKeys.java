package io.agenticbox.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Deterministic canonical keys for session/compaction item comparison, mirroring
 * {@code getCanonicalLegacyCompactionKey}/{@code sortLegacyCompactionValue} in
 * {@code packages/agentic/src/runStateLegacyCompaction.ts}.
 *
 * <p>A canonical key is a JSON string with object keys recursively sorted, so two
 * items that are structurally equal but serialize their object fields in a
 * different order produce the same key.</p>
 */
public final class CompactionKeys {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CompactionKeys() {
    }

    /** Canonical JSON string for a JSON value. */
    public static String canonicalKey(JsonNode value) {
        JsonNode sorted = sort(value);
        try {
            return MAPPER.writeValueAsString(sorted);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize canonical compaction key", e);
        }
    }

    /** Canonical JSON string for a session item (type + identity + data). */
    public static String canonicalKey(Model.Item item) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("type", kindToType(item));
        if (item.id() != null) {
            node.put("id", item.id());
        }
        if (item.name() != null) {
            node.put("name", item.name());
        }
        node.set("data", item.data());
        return canonicalKey(node);
    }

    /** Recursively sorts object keys (arrays keep order). Mirrors {@code sortLegacyCompactionValue}. */
    public static JsonNode sort(JsonNode value) {
        if (value == null || value.isNull()) {
            return NullNode.instance;
        }
        if (value.isObject()) {
            ObjectNode sorted = MAPPER.createObjectNode();
            List<String> keys = new ArrayList<>();
            value.fieldNames().forEachRemaining(keys::add);
            Collections.sort(keys);
            for (String key : keys) {
                sorted.set(key, sort(value.get(key)));
            }
            return sorted;
        }
        if (value.isArray()) {
            ArrayNode array = MAPPER.createArrayNode();
            value.forEach(element -> array.add(sort(element)));
            return array;
        }
        return value.deepCopy();
    }

    private static String kindToType(Model.Item item) {
        return switch (item.kind()) {
            case SYSTEM -> "system";
            case USER -> "user";
            case ASSISTANT -> "assistant";
            case TOOL_CALL -> "function_call";
            case TOOL_RESULT -> "function_call_output";
            // A bridged protocol item stands for itself, so the key uses its own discriminator.
            case OTHER -> {
                JsonNode data = item.data();
                yield data != null && data.isObject() ? data.path("type").asText("unknown") : "unknown";
            }
        };
    }
}
