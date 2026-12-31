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
        return stringify(value, Options.defaults());
    }

    public static String prettyStringify(Object value) {
        return prettyStringify(value, Options.defaults());
    }

    public static String stringify(Object value, Options options) {
        StringBuilder out = new StringBuilder();
        write(value(value, options), out, 0, false);
        return out.toString();
    }

    public static String prettyStringify(Object value, Options options) {
        StringBuilder out = new StringBuilder();
        write(value(value, options), out, 0, true);
        return out.toString();
    }

    /**
     * Converts a value tree into JSON-ready scalars, maps and lists. Mirrors
     * {@code stableJsonValue} from {@code sandbox/shared/stableJson.ts}.
     *
     * <p>Java has no first-class function value, so "function-like" values (lambdas and the
     * {@code java.util.function} interfaces) stand in for TypeScript functions: without an
     * {@code encodeFunction} hook they are dropped (serialised as {@code null}), which is what
     * {@code JSON.stringify} does to a bare function.</p>
     */
    public static Object value(Object value) {
        return value(value, Options.defaults());
    }

    public static Object value(Object value, Options options) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[] bytes) {
            return options.encodeBytes != null ? options.encodeBytes.apply(bytes) : defaultBytes(bytes);
        }
        if (value instanceof char[] chars) {
            return new String(chars);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(String.valueOf(entry.getKey()), value(entry.getValue(), options));
            }
            return sorted;
        }
        if (value instanceof Collection<?> collection) {
            List<Object> items = new ArrayList<>(collection.size());
            for (Object item : collection) {
                items.add(value(item, options));
            }
            return items;
        }
        if (value.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(value);
            List<Object> items = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                items.add(value(java.lang.reflect.Array.get(value, i), options));
            }
            return items;
        }
        if (value instanceof CharSequence || value instanceof Character || value instanceof Boolean
            || value instanceof Number || value instanceof Enum<?> || value instanceof Temporal) {
            return value;
        }
        if (isFunctionLike(value)) {
            return options.encodeFunction != null ? options.encodeFunction.apply(value) : null;
        }
        if (options.encodeNonPlainObject != null) {
            return options.encodeNonPlainObject.apply(value);
        }
        return value.toString();
    }

    private static Map<String, Object> defaultBytes(byte[] bytes) {
        Map<String, Object> encoded = new TreeMap<>();
        List<Object> data = new ArrayList<>(bytes.length);
        for (byte b : bytes) {
            data.add(b & 0xFF);
        }
        encoded.put("data", data);
        encoded.put("type", "Uint8Array");
        return encoded;
    }

    private static boolean isFunctionLike(Object value) {
        return value instanceof java.util.function.Function<?, ?>
                || value instanceof java.util.function.BiFunction<?, ?, ?>
                || value instanceof java.util.function.Supplier<?>
                || value instanceof java.util.function.Consumer<?>
                || value instanceof java.util.function.Predicate<?>
                || value instanceof Runnable
                || value instanceof java.util.concurrent.Callable<?>;
    }

    /**
     * Encoding hooks matching {@code StableJsonValueOptions}. Every hook is optional; an unset hook
     * keeps the default encoding.
     */
    public static final class Options {

        private final java.util.function.Function<byte[], Object> encodeBytes;
        private final java.util.function.Function<Object, Object> encodeFunction;
        private final java.util.function.Function<Object, Object> encodeNonPlainObject;

        private Options(java.util.function.Function<byte[], Object> encodeBytes,
                        java.util.function.Function<Object, Object> encodeFunction,
                        java.util.function.Function<Object, Object> encodeNonPlainObject) {
            this.encodeBytes = encodeBytes;
            this.encodeFunction = encodeFunction;
            this.encodeNonPlainObject = encodeNonPlainObject;
        }

        public static Options defaults() {
            return new Options(null, null, null);
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {

            private java.util.function.Function<byte[], Object> encodeBytes;
            private java.util.function.Function<Object, Object> encodeFunction;
            private java.util.function.Function<Object, Object> encodeNonPlainObject;

            public Builder encodeBytes(java.util.function.Function<byte[], Object> hook) {
                this.encodeBytes = hook;
                return this;
            }

            public Builder encodeFunction(java.util.function.Function<Object, Object> hook) {
                this.encodeFunction = hook;
                return this;
            }

            public Builder encodeNonPlainObject(java.util.function.Function<Object, Object> hook) {
                this.encodeNonPlainObject = hook;
                return this;
            }

            public Options build() {
                return new Options(encodeBytes, encodeFunction, encodeNonPlainObject);
            }
        }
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
