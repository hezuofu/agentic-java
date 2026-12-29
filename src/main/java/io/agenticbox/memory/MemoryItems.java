package io.agenticbox.memory;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Objects;

/**
 * Deep-clone, snapshot-validation and structural-equality helpers for session
 * history items, mirroring {@code cloneAgentItem}/{@code snapshotAgentItems}/
 * {@code trySnapshotAgentItems}/{@code structurallyEqual} in
 * {@code packages/agentic/src/memory/memorySession.ts}.
 *
 * <p>Items are {@link Model.Item} records; deep clone reconstructs the record with
 * a fresh deep copy of its JSON data. Jackson's {@code JsonNode.equals} performs
 * structural (order-insensitive) object comparison, matching the TS
 * {@code structurallyEqual}.</p>
 */
public final class MemoryItems {
    private MemoryItems() {
    }

    public static Model.Item cloneItem(Model.Item item) {
        if (item == null) {
            return null;
        }
        return new Model.Item(item.kind(), item.id(), item.name(), item.data());
    }

    public static List<Model.Item> cloneItems(List<Model.Item> items) {
        if (items == null) {
            return List.of();
        }
        return items.stream().map(MemoryItems::cloneItem).toList();
    }

    /**
     * Returns a deep snapshot of the items, or {@code null} when any item is
     * invalid (mirrors {@code trySnapshotAgentItems}).
     */
    public static List<Model.Item> trySnapshotItems(List<Model.Item> items) {
        try {
            return snapshotItems(items);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Validates and deep-snapshots items, throwing {@link UserError} on invalid
     * data (mirrors {@code snapshotAgentItems}).
     */
    public static List<Model.Item> snapshotItems(List<Model.Item> items) {
        if (items == null) {
            throw new UserError("Session history items must be an array.");
        }
        for (Model.Item item : items) {
            validateItem(item);
        }
        return cloneItems(items);
    }

    private static void validateItem(Model.Item item) {
        if (item == null) {
            throw new UserError("Session history items contain invalid or unsupported data.");
        }
        if (item.kind() == null) {
            throw new UserError("Session history item kind is required.");
        }
        if (item.data() == null) {
            throw new UserError("Session history item data is required.");
        }
    }

    /** Structural equality over items/lists/JsonNode, mirroring {@code structurallyEqual}. */
    public static boolean structurallyEqual(Object left, Object right) {
        if (left == right) {
            return true;
        }
        if (left instanceof List<?> l && right instanceof List<?> r) {
            if (l.size() != r.size()) {
                return false;
            }
            for (int i = 0; i < l.size(); i++) {
                if (!structurallyEqual(l.get(i), r.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (left instanceof Model.Item li && right instanceof Model.Item ri) {
            return li.kind() == ri.kind()
                    && Objects.equals(li.id(), ri.id())
                    && Objects.equals(li.name(), ri.name())
                    && jsonEquals(li.data(), ri.data());
        }
        if (left instanceof JsonNode ln && right instanceof JsonNode rn) {
            return ln.equals(rn);
        }
        return Objects.equals(left, right);
    }

    private static boolean jsonEquals(JsonNode a, JsonNode b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.equals(b);
    }
}
