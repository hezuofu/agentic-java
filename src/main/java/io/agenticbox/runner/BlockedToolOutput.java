package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Builds the stand-in record that replaces a tool result whose output a guardrail rejected,
 * mirroring {@code buildBlockedToolOutputRawItem} and the canonical-payload checks from
 * {@code runner/blockedOutputPersistence.ts}.
 *
 * <p>The replacement keeps the call's identity — name, namespace, call id, and any id or status the
 * provider assigned — and replaces only the payload, so the conversation still pairs the call with a
 * result while the rejected content is gone. Field order is part of the contract: the canonical check
 * compares serialised JSON, so a rebuilt item must serialise exactly like the reference's.</p>
 */
public final class BlockedToolOutput {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String FUNCTION_CALL_RESULT = "function_call_result";

    private BlockedToolOutput() {
    }

    /** Mirrors {@code buildBlockedToolOutputRawItem} with the default placeholder. */
    public static ObjectNode sanitize(JsonNode rawItem) {
        return sanitize(rawItem, OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT);
    }

    /**
     * Mirrors {@code buildBlockedToolOutputRawItem}: a {@code function_call_result} carrying the
     * blocked message instead of its output.
     *
     * @throws IllegalArgumentException when the item is not a function call result
     */
    public static ObjectNode sanitize(JsonNode rawItem, String blockedMessage) {
        if (rawItem == null || !rawItem.isObject()
                || !FUNCTION_CALL_RESULT.equals(text(rawItem, "type"))) {
            throw new IllegalArgumentException("Expected a function_call_result item");
        }
        String name = text(rawItem, "name");
        String callId = text(rawItem, "callId");
        if (name == null || callId == null) {
            throw new IllegalArgumentException("function_call_result requires name and callId");
        }
        var node = MAPPER.createObjectNode();
        node.put("type", FUNCTION_CALL_RESULT);
        node.put("name", name);
        putIfText(node, "namespace", text(rawItem, "namespace"));
        node.put("callId", callId);
        node.put("output", blockedMessage == null
                ? OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT : blockedMessage);
        putIfText(node, "id", text(rawItem, "id"));
        putIfText(node, "status", text(rawItem, "status"));
        return node;
    }

    /** Mirrors {@code isCanonicalBlockedOutputPayload} with the default placeholder. */
    public static boolean isCanonicalPayload(JsonNode item) {
        return isCanonicalPayload(item, OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT);
    }

    /**
     * Mirrors {@code isCanonicalBlockedOutputPayloadForMessage}: the item is exactly the stand-in, so
     * a restored placeholder can be recognised without trusting its provenance.
     */
    public static boolean isCanonicalPayload(JsonNode item, String blockedMessage) {
        if (item == null || !item.isObject()) return false;
        try {
            return item.equals(sanitize(item, blockedMessage));
        } catch (RuntimeException notAResult) {
            return false;
        }
    }

    private static void putIfText(ObjectNode node, String field, String value) {
        if (value != null) node.put(field, value);
    }

    private static String text(JsonNode node, String field) {
        var value = node == null ? null : node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }
}
