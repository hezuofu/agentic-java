package io.agenticbox.sandbox.snapshot;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory remote snapshot store for local use and testing. Mirrors
 * {@code InMemoryRemoteSnapshotStore}. Not durable and not safe for
 * cross-process resume.
 */
public final class InMemoryRemoteSnapshotStore implements RemoteSnapshotStore {
    private final Map<String, Entry> snapshots = new HashMap<>();

    @Override
    public SaveResult save(byte[] data, String id, Map<String, Object> metadata) {
        String snapshotId = id == null || id.isEmpty() ? UUID.randomUUID().toString() : id;
        Map<String, Object> copiedMetadata = metadata == null ? null : new HashMap<>(metadata);
        snapshots.put(snapshotId, new Entry(data.clone(), copiedMetadata));
        return new SaveResult(snapshotId, copiedMetadata == null ? null : new HashMap<>(copiedMetadata));
    }

    @Override
    public LoadResult load(String id) {
        Entry entry = snapshots.get(id);
        if (entry == null) {
            throw new SnapshotNotFoundException("Remote snapshot not found: " + id);
        }
        return new LoadResult(entry.data().clone(), Optional.ofNullable(entry.metadata())
                .map(HashMap::new));
    }

    @Override
    public void delete(String id) {
        snapshots.remove(id);
    }

    @Override
    public boolean exists(String id) {
        return snapshots.containsKey(id);
    }

    private record Entry(byte[] data, Map<String, Object> metadata) {
    }

    public static final class SnapshotNotFoundException extends RuntimeException {
        public SnapshotNotFoundException(String message) {
            super(message);
        }
    }
}
