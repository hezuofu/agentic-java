package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.snapshot.SnapshotSpec;

/**
 * How one run obtains its sandbox session, mirroring {@code SandboxRunConfig} in
 * {@code client.ts}.
 *
 * <p>Every field except {@link #cwd} is alternative input: the runtime uses whichever session
 * source is present and never merges two of them.</p>
 *
 * @param client backend creating or reattaching the session
 * @param options backend options
 * @param session an already-live session to use as-is
 * @param sessionState serialized provider state to resume from
 * @param manifest manifest for a fresh session
 * @param snapshot snapshot to restore into a fresh session
 * @param concurrencyLimits ceilings for staged files
 * @param archiveLimits ceilings for archive extraction, or {@code null} for the backend default
 * @param cwd workspace-relative POSIX working directory for the built-in sandbox tools
 */
public record SandboxRunConfig(SandboxClient client, SandboxClientOptions options,
                               SandboxSession session, Object sessionState, Manifest manifest,
                               SnapshotSpec snapshot, SandboxConcurrencyLimits concurrencyLimits,
                               SandboxArchiveLimits archiveLimits, String cwd) {

    public SandboxRunConfig {
        if (cwd != null && (cwd.isBlank() || cwd.startsWith("/"))) {
            throw new IllegalArgumentException(
                    "Sandbox cwd must be a non-empty workspace-relative POSIX path, got " + cwd);
        }
    }

    /** One source per run; {@code null} when the config names none. */
    public String sessionSource() {
        if (session != null) return "session";
        if (sessionState != null) return "sessionState";
        if (snapshot != null) return "snapshot";
        if (manifest != null) return "manifest";
        return null;
    }

    public static SandboxRunConfig forManifest(Manifest manifest) {
        return new SandboxRunConfig(null, null, null, null, manifest, null, null, null, null);
    }

    public SandboxRunConfig withClient(SandboxClient value) {
        return new SandboxRunConfig(value, options, session, sessionState, manifest, snapshot,
                concurrencyLimits, archiveLimits, cwd);
    }

    public SandboxRunConfig withCwd(String value) {
        return new SandboxRunConfig(client, options, session, sessionState, manifest, snapshot,
                concurrencyLimits, archiveLimits, value);
    }
}
