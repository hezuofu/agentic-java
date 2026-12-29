package io.agenticbox.sandbox.snapshot;

/** A concrete snapshot. Mirrors {@code Snapshot} in snapshot.ts. */
public interface Snapshot {
    String id();

    String type();
}
