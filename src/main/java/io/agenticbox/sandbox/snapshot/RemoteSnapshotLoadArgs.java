package io.agenticbox.sandbox.snapshot;

/** Arguments for load/exists. Mirrors {@code RemoteSnapshotLoadArgs}. */
public record RemoteSnapshotLoadArgs(String id) {

    public RemoteSnapshotLoadArgs {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Snapshot id must be non-empty.");
        }
    }

    public static RemoteSnapshotLoadArgs of(String id) {
        return new RemoteSnapshotLoadArgs(id);
    }
}
