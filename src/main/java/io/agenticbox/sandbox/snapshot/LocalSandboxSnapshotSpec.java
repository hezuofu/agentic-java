package io.agenticbox.sandbox.snapshot;

/**
 * The snapshot specs a local sandbox accepts. Mirrors the TypeScript union
 * {@code LocalSandboxSnapshotSpec = LocalSnapshotSpec | RemoteSnapshotSpec | NoopSnapshotSpec};
 * the sealed permits clause is the JVM form of that union.
 */
public sealed interface LocalSandboxSnapshotSpec extends SnapshotSpec
        permits LocalSnapshotSpec, RemoteSnapshotSpec, NoopSnapshotSpec {
}
