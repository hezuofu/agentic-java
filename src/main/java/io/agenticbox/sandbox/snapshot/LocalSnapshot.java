package io.agenticbox.sandbox.snapshot;

/**
 * A snapshot stored on the local filesystem. Mirrors {@code LocalSnapshot} in
 * {@code sandboxes/types.ts}.
 *
 * @param id snapshot id
 * @param path filesystem path holding the snapshot
 */
public record LocalSnapshot(String id, String path) implements LocalSandboxSnapshot {

    public LocalSnapshot {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("local snapshot requires an id");
        }
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("local snapshot requires a path");
        }
    }

    @Override
    public String type() {
        return "local";
    }
}
