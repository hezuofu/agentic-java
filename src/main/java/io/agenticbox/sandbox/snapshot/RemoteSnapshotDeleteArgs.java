package io.agenticbox.sandbox.snapshot;

/** Arguments for delete. Mirrors {@code RemoteSnapshotDeleteArgs}. */
public record RemoteSnapshotDeleteArgs(String id) {

    public RemoteSnapshotDeleteArgs {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Snapshot id must be non-empty.");
        }
    }

    public static RemoteSnapshotDeleteArgs of(String id) {
        return new RemoteSnapshotDeleteArgs(id);
    }
}
