package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test-time snapshot copying mirroring {@code snapshotTestingValue} in
 * {@code src/utils/testingSnapshot.ts}.
 *
 * <p>Mutable containers ({@link JsonNode}, {@code byte[]}, {@link Map}, {@link List}) are
 * detached so a recorded test double cannot be mutated after capture, while cycles and shared
 * references are preserved within a snapshot. Opaque non-container objects keep their runtime
 * identity (the Java analog of preserving signals, callbacks, and class instances).
 */
public final class TestingSnapshots {
    private TestingSnapshots() {}

    /** Creates a detached snapshot of {@code value}. */
    public static Object snapshot(Object value) {
        return snapshot(value, new IdentityHashMap<>());
    }

    /** Creates a detached snapshot of a {@link JsonNode}. */
    public static JsonNode snapshot(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }

    private static Object snapshot(Object value, IdentityHashMap<Object, Object> seen) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof JsonNode || value instanceof byte[]
                || value instanceof Map || value instanceof List)) {
            return value;
        }
        Object existing = seen.get(value);
        if (existing != null) {
            return existing;
        }
        if (value instanceof JsonNode node) {
            JsonNode copy = node.deepCopy();
            seen.put(value, copy);
            return copy;
        }
        if (value instanceof byte[] bytes) {
            byte[] copy = bytes.clone();
            seen.put(value, copy);
            return copy;
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new HashMap<>();
            seen.put(value, copy);
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                copy.put(snapshot(entry.getKey(), seen), snapshot(entry.getValue(), seen));
            }
            return copy;
        }
        List<?> list = (List<?>) value;
        List<Object> copy = new ArrayList<>(list.size());
        seen.put(value, copy);
        for (Object element : list) {
            copy.add(snapshot(element, seen));
        }
        return copy;
    }
}
