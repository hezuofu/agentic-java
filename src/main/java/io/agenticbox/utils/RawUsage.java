package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Detached JSON snapshot of a provider's raw usage payload. Mirrors
 * {@code snapshotRawUsage} from {@code utils/rawUsage.ts}.
 *
 * <p>TypeScript has to walk the value by hand because a provider may hand back class instances,
 * cycles or non-JSON leaves, and anything invalid makes the snapshot undefined rather than throwing.
 * A Jackson tree is already JSON, so "not an object" and "object" are the only two cases: the clone
 * is a deep copy that no later mutation of the source can reach.</p>
 */
public final class RawUsage {

    private RawUsage() {
    }

    /**
     * Returns a detached object snapshot of the raw usage payload.
     *
     * @param rawUsage the provider payload, may be {@code null}
     * @return an independent object copy, or {@code null} when the payload is absent or not an object
     */
    public static ObjectNode snapshotRawUsage(JsonNode rawUsage) {
        if (rawUsage == null || !rawUsage.isObject()) {
            return null;
        }
        return ((ObjectNode) rawUsage).deepCopy();
    }
}
