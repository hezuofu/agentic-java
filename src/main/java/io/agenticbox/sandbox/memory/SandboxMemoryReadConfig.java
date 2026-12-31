package io.agenticbox.sandbox.memory;

/**
 * Read-side memory settings, mirroring {@code MemoryReadConfig} in
 * {@code src/sandbox/capabilities/memory.ts}.
 *
 * <p>Both fields are optional on the TypeScript side, so they stay boxed here: {@code null} means
 * the caller said nothing, which is different from an explicit {@code false}.</p>
 */
public record SandboxMemoryReadConfig(Boolean enabled, Boolean liveUpdate) {

    /** Defaults for a bare {@code read: true}. */
    public static final SandboxMemoryReadConfig DEFAULT = new SandboxMemoryReadConfig(null, null);

    public static SandboxMemoryReadConfig of(Boolean enabled, Boolean liveUpdate) {
        return new SandboxMemoryReadConfig(enabled, liveUpdate);
    }

    /** Whether reading is enabled, falling back to {@code fallback} when unset. */
    public boolean enabledOrDefault(boolean fallback) {
        return enabled == null ? fallback : enabled;
    }

    /** Whether live updates are enabled, falling back to {@code fallback} when unset. */
    public boolean liveUpdateOrDefault(boolean fallback) {
        return liveUpdate == null ? fallback : liveUpdate;
    }
}
