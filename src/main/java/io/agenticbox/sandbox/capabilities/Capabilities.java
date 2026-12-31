package io.agenticbox.sandbox.capabilities;

import java.util.List;

/**
 * Mirrors the {@code Capabilities} namespace object in
 * {@code sandbox/capabilities/index.ts}, whose single member {@code default()} builds the
 * baseline capability set for a sandbox run.
 */
public final class Capabilities {

    private Capabilities() {
    }

    /** {@code [filesystem(), shell(), compaction()]}, in that order, as in the reference. */
    public static List<Capability> defaultCapabilities() {
        return List.of(FilesystemCapability.filesystem(), ShellCapability.shell(),
                CompactionCapability.compaction());
    }
}
