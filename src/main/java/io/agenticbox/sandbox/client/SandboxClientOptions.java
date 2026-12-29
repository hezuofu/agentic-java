package io.agenticbox.sandbox.client;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Backend-defined creation options, mirroring {@code SandboxClientOptions} in
 * {@code client.ts} ({@code Record<string, unknown>}).
 *
 * <p>The TypeScript type is an unconstrained record because every backend reads
 * its own keys. Java cannot express that as a bare map without losing the
 * option readers, so this wrapper keeps the raw map and adds the three readers
 * the runtime normalizes out of it ({@code readSnapshotOption},
 * {@code readConcurrencyLimitsOption}, {@code readArchiveLimitsOption}).</p>
 *
 * <p>Where TypeScript performs a bare cast, these readers return {@code null}
 * when the stored value is not of the expected shape: the TS cast fails later
 * and far away, whereas a JVM type check at the boundary is both stricter and
 * cheaper to diagnose.</p>
 */
public final class SandboxClientOptions {

    private static final SandboxClientOptions EMPTY = new SandboxClientOptions(Map.of());

    private final Map<String, Object> values;

    private SandboxClientOptions(Map<String, Object> values) {
        this.values = values;
    }

    public static SandboxClientOptions empty() {
        return EMPTY;
    }

    public static SandboxClientOptions of(Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            return EMPTY;
        }
        return new SandboxClientOptions(Collections.unmodifiableMap(new LinkedHashMap<>(values)));
    }

    /** Returns the raw options map. */
    public Map<String, Object> asMap() {
        return values;
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    public boolean contains(String key) {
        return values.containsKey(key);
    }

    /** Returns the raw value for {@code key}, or {@code null} when absent. */
    public Object get(String key) {
        return values.get(key);
    }

    /** Mirrors {@code readSnapshotOption}: only a {@code SnapshotSpec} value is accepted. */
    public io.agenticbox.sandbox.snapshot.SnapshotSpec snapshotOption() {
        return values.get("snapshot") instanceof io.agenticbox.sandbox.snapshot.SnapshotSpec snapshot
                ? snapshot
                : null;
    }

    /** Mirrors {@code readConcurrencyLimitsOption}. */
    public SandboxConcurrencyLimits concurrencyLimitsOption() {
        return values.get("concurrencyLimits") instanceof SandboxConcurrencyLimits limits ? limits : null;
    }

    /** Mirrors {@code readArchiveLimitsOption}. A stored {@code null} stays {@code null}. */
    public io.agenticbox.sandbox.archive.SandboxArchiveLimits archiveLimitsOption() {
        return values.get("archiveLimits") instanceof io.agenticbox.sandbox.archive.SandboxArchiveLimits limits
                ? limits
                : null;
    }
}
