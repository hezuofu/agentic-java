package io.agenticbox.sandbox.snapshot;

/**
 * The snapshots a local sandbox can hold. Mirrors the TypeScript union
 * {@code LocalSandboxSnapshot = LocalSnapshot | RemoteSnapshot}; the sealed permits clause is the
 * JVM form of that union.
 */
public sealed interface LocalSandboxSnapshot extends Snapshot
        permits LocalSnapshot, RemoteSnapshot {
}
