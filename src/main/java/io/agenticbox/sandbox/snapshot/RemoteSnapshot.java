package io.agenticbox.sandbox.snapshot;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A snapshot kept in a {@link RemoteSnapshotStore}. Mirrors {@code RemoteSnapshot} in
 * {@code snapshot.ts}.
 *
 * @param id store-assigned snapshot id
 * @param metadata provider metadata recorded with the snapshot, or null
 */
public record RemoteSnapshot(String id, Map<String, Object> metadata)
        implements LocalSandboxSnapshot {

    public RemoteSnapshot {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("remote snapshot requires an id");
        }
        metadata = metadata == null ? null : Map.copyOf(new LinkedHashMap<>(metadata));
    }

    @Override
    public String type() {
        return "remote";
    }
}
