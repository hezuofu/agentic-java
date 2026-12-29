package io.agenticbox.sandbox.shared;

import java.nio.charset.StandardCharsets;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Canonical JSON serialization used for fingerprints and manifests. Mirrors
 * {@code sandbox/shared/stableJson.ts}: object keys are sorted, arrays keep their order and
 * {@code Uint8Array} payloads become {@code {"data":[...],"type":"Uint8Array"}}.
 */
public final class StableJson {

    private StableJson() {}

    public static String stringify(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out, 0, false);
        return out.toString();
    }

    public static String prettyStringify(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out, 0, true);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out, int indent, boolean pretty) {
        if (value == null) {
            out.append("null");
            return;
        }
        if (value instanceof byte[] bytes) {
            Map<String, Object> encoded = new TreeMap<>();
            List<Object> data = new ArrayList<>(bytes.length);
            for (byte b : bytes) {
                data.add(b & 0xFF);
            }
            encoded.put("data", data);
            encoded.put("type", "Uint8Array");
            write(encoded, out, indent, pretty);
            return;
        }
        if (value instanceof Boolean || value instanceof Integer || value instanceof Long
            || value instanceof Short || value instanceof Byte) {
            out.append(value);
            return;
        }
        if (value instanceof Double || value instanceof Float) {
            double number = ((Number) value).doubleValue();
            if (Double.isNaN(number) || Double.isInfinite(number)) {
                out.append("null");
            } else if (number == Math.rint(number) && Math.abs(number) < 1e15) {
                out.append((long) number);
            } else {
                out.append(number);
            }
            return;
        }
        if (value instanceof CharSequence || value instanceof Character) {
            writeString(String.valueOf(value), out);
            return;
        }
        if (value instanceof Temporal) {
            writeString(value.toString(), out);
            return;
        }
        if (value instanceof Map<?, ?> map) {
            writeObject(map, out, indent, pretty);
            return;
        }
        if (value instanceof Collection<?> collection) {
            writeArray(collection, out, indent, pretty);
            return;
        }
        if (value.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(value);
            List<Object> items = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                items.add(java.lang.reflect.Array.get(value, i));
            }
            writeArray(items, out, indent, pretty);
            return;
        }
        // Unknown objects fall back to their text form so callers never get silent nulls.
        writeString(value.toString(), out);
    }

    private static void writeObject(Map<?, ?> map, StringBuilder out, int indent, boolean pretty) {
        Map<String, Object> sorted = new TreeMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            sorted.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        if (sorted.isEmpty()) {
            out.append("{}");
            return;
        }
        out.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> entry : sorted.entrySet()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            if (pretty) {
                out.append('\n').append("  ".repeat(indent + 1));
            }
            writeString(entry.getKey(), out);
            out.append(pretty ? ": " : ":");
            write(entry.getValue(), out, indent + 1, pretty);
        }
        if (pretty) {
            out.append('\n').append("  ".repeat(indent));
        }
        out.append('}');
    }

    private static void writeArray(Collection<?> values, StringBuilder out, int indent, boolean pretty) {
        if (values.isEmpty()) {
            out.append("[]");
            return;
        }
        out.append('[');
        boolean first = true;
        for (Object item : values) {
            if (!first) {
                out.append(',');
            }
            first = false;
            if (pretty) {
                out.append('\n').append("  ".repeat(indent + 1));
            }
            write(item, out, indent + 1, pretty);
        }
        if (pretty) {
            out.append('\n').append("  ".repeat(indent));
        }
        out.append(']');
    }

    private static void writeString(String value, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /** Convenience for callers that want the canonical bytes directly. */
    public static byte[] toBytes(Object value) {
        return stringify(value).getBytes(StandardCharsets.UTF_8);
    }

    /** Deep-copies a map into an insertion-ordered holder; useful for test fixtures. */
    public static Map<String, Object> ordered(Map<String, Object> value) {
        return new LinkedHashMap<>(value);
    }
}
