package io.agenticbox.sandbox.shared;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lenient readers for decoded JSON, mirroring {@code typeGuards.ts}.
 *
 * <p>TypeScript narrows {@code unknown} with type predicates and the callers rely on
 * {@code undefined} for "wrong shape". Java has no {@code unknown}, so these take {@link Object}
 * (usually a value read out of a {@link Map}) and return {@code null} where TypeScript returns
 * {@code undefined}.</p>
 */
public final class TypeGuards {

    private TypeGuards() {}

    /** {@code typeof value === 'object' && value !== null && !Array.isArray(value)}. */
    public static boolean isRecord(Object value) {
        return value instanceof Map<?, ?>;
    }

    /** A record whose every value is a string. */
    public static boolean isStringRecord(Object value) {
        if (!(value instanceof Map<?, ?> map)) return false;
        for (Object entry : map.values()) {
            if (!(entry instanceof String)) return false;
        }
        return true;
    }

    /** The string at {@code key}, or {@code null} when absent or not a string. */
    public static String readOptionalString(Map<String, ?> value, String key) {
        if (value == null) return null;
        Object result = value.get(key);
        return result instanceof String text ? text : null;
    }

    /** The string at {@code key}, stringifying anything that is present. */
    public static String readString(Map<String, ?> value, String key) {
        return readString(value, key, "");
    }

    /**
     * The string at {@code key}; {@code undefined} and {@code null} read as {@code fallback},
     * anything else is stringified as TypeScript's {@code String(result)} would.
     */
    public static String readString(Map<String, ?> value, String key, String fallback) {
        if (value == null) return fallback;
        Object result = value.get(key);
        return result == null ? fallback : String.valueOf(result);
    }

    /** Every numeric element, or {@code null} when the value is not a list. */
    public static List<Double> readOptionalNumberArray(Object value) {
        if (!(value instanceof List<?> list)) return null;
        List<Double> numbers = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (entry instanceof Number number) numbers.add(number.doubleValue());
        }
        return numbers;
    }

    /** Every string element; a non-list reads as empty. */
    public static List<String> readStringArray(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<String> strings = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (entry instanceof String text) strings.add(text);
        }
        return strings;
    }

    /** The value as a string-keyed record, or {@code null} when it is not a record. */
    public static Map<String, Object> readOptionalRecord(Object value) {
        if (!(value instanceof Map<?, ?> map)) return null;
        return stringKeys(map);
    }

    /** The numeric value at {@code key}, or {@code null} when absent or not a number. */
    public static Double readOptionalNumber(Map<String, ?> value, String key) {
        if (value == null) return null;
        Object result = value.get(key);
        return result instanceof Number number ? number.doubleValue() : null;
    }

    /** The boolean value at {@code key}, or {@code null} when absent or not a boolean. */
    public static Boolean readOptionalBoolean(Map<String, ?> value, String key) {
        if (value == null) return null;
        Object result = value.get(key);
        return result instanceof Boolean flag ? flag : null;
    }

    /** Every record element, or {@code null} when the value is not a list. */
    public static List<Map<String, Object>> readOptionalRecordArray(Object value) {
        if (!(value instanceof List<?> list)) return null;
        List<Map<String, Object>> records = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (entry instanceof Map<?, ?> map) records.add(stringKeys(map));
        }
        return records;
    }

    /** The value as a string-valued record, or {@code null} when any value is not a string. */
    public static Map<String, String> readOptionalStringRecord(Object value) {
        if (!(value instanceof Map<?, ?> map)) return null;
        Map<String, String> record = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof String text)) {
                return null;
            }
            record.put(key, text);
        }
        return record;
    }

    /** Keeps string keys only; a non-string key is skipped rather than failing the read. */
    private static Map<String, Object> stringKeys(Map<?, ?> map) {
        Map<String, Object> record = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() instanceof String key) record.put(key, entry.getValue());
        }
        return record;
    }
}
