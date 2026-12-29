package io.agenticbox.sandbox.snapshot;

import java.util.LinkedHashMap;
import java.util.Map;

/** Arguments for {@link RemoteSnapshotStore#save}. Mirrors {@code RemoteSnapshotSaveArgs}. */
public record RemoteSnapshotSaveArgs(String id, byte[] data, Map<String, Object> metadata) {

    public RemoteSnapshotSaveArgs {
        if (data == null) {
            throw new IllegalArgumentException("Snapshot data must be provided.");
        }
        data = data.clone();
        metadata = metadata == null
            ? null
            : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    }

    /** Save args without an explicit id; the store assigns one. */
    public static RemoteSnapshotSaveArgs of(byte[] data, Map<String, Object> metadata) {
        return new RemoteSnapshotSaveArgs(null, data, metadata);
    }

    @Override
    public byte[] data() {
        return data.clone();
    }
}
