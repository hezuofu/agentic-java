package io.agenticbox.sandbox.snapshot;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A spec that keeps snapshots in a {@link RemoteSnapshotStore}. Mirrors
 * {@code RemoteSnapshotSpec} in {@code snapshot.ts}.
 *
 * @param id optional snapshot id; when null the store assigns one on save
 * @param store the backing store
 * @param metadata metadata attached to saved snapshots, or null
 */
public record RemoteSnapshotSpec(String id, RemoteSnapshotStore store, Map<String, Object> metadata)
        implements LocalSandboxSnapshotSpec {

    public RemoteSnapshotSpec {
        Objects.requireNonNull(store, "remote snapshot spec requires a store");
        metadata = metadata == null ? null : Map.copyOf(new LinkedHashMap<>(metadata));
    }

    public static RemoteSnapshotSpec of(RemoteSnapshotStore store) {
        return new RemoteSnapshotSpec(null, store, null);
    }

    @Override
    public String type() {
        return "remote";
    }
}
