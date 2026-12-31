package io.agenticbox.sandbox.snapshot;

/**
 * A spec for filesystem snapshots. Mirrors {@code LocalSnapshotSpec} in
 * {@code sandboxes/types.ts}.
 *
 * @param baseDir directory snapshots are written to; null keeps the sandbox default
 */
public record LocalSnapshotSpec(String baseDir) implements LocalSandboxSnapshotSpec {

    public static LocalSnapshotSpec of() {
        return new LocalSnapshotSpec(null);
    }

    public static LocalSnapshotSpec of(String baseDir) {
        return new LocalSnapshotSpec(baseDir);
    }

    @Override
    public String type() {
        return "local";
    }
}
