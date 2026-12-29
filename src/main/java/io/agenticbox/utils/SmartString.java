package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Human-friendly string formatting and binary type guards mirroring
 * {@code src/utils/smartString.ts}.
 *
 * <p>Byte arrays render as a bounded hex preview so debug workflows never dump full
 * sensitive payloads. JSON values are rendered via the shared {@link Agent} mapper and
 * opaque non-JSON objects fall back to {@link String#valueOf}.
 */
public final class SmartString {
    private static final int BYTE_PREVIEW_LIMIT = 20;

    private SmartString() {}

    /** Produces a human-friendly representation, preserving byte-preview detail. */
    public static String toSmartString(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof byte[] bytes) {
            return formatByteArray(bytes);
        }
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof JsonNode node) {
            return node.toString();
        }
        if (value instanceof Map || value instanceof List) {
            try {
                return Agent.json(value).toString();
            } catch (Exception e) {
                return "[object with circular references]";
            }
        }
        return String.valueOf(value);
    }

    /**
     * Detects a serialized Buffer snapshot emitted by {@code JSON.parse} of some tool
     * outputs: {@code {type: 'Buffer', data: number[]}}.
     */
    public static boolean isSerializedBufferSnapshot(JsonNode value) {
        return value != null && value.isObject()
                && "Buffer".equals(value.path("type").asText())
                && value.path("data").isArray();
    }

    /** Formats raw bytes as {@code [byte array 0x01 0x02 ... (N bytes)]}. */
    public static String formatByteArray(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "[byte array (0 bytes)]";
        }
        int previewLength = Math.min(bytes.length, BYTE_PREVIEW_LIMIT);
        List<String> parts = new ArrayList<>(previewLength);
        for (int i = 0; i < previewLength; i++) {
            parts.add(formatByte(bytes[i]));
        }
        String ellipsis = bytes.length > BYTE_PREVIEW_LIMIT ? " …" : "";
        return "[byte array " + String.join(" ", parts) + ellipsis
                + " (" + bytes.length + " bytes)]";
    }

    private static String formatByte(byte value) {
        String hex = Integer.toHexString(value & 0xff);
        return "0x" + (hex.length() == 1 ? "0" + hex : hex);
    }
}
