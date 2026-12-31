package io.agenticbox.sandbox.session;

import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.snapshot.Snapshot;
import java.util.Map;

/**
 * Live sandbox session state. Mirrors the {@code SandboxSessionState} interface in
 * {@code sandbox/session.ts}: the manifest is the only required member, everything else is
 * optional and provider-defined.
 *
 * <p>TypeScript allows arbitrary extra members ({@code [key: string]: unknown}); the JVM port keeps
 * the well-known fields and leaves provider extras to the backend's own type, which is why this is
 * an interface rather than a record.</p>
 */
public interface SandboxSessionState {

    /** The resolved manifest this session was created from. */
    Manifest manifest();

    /** Snapshot handle when the session was restored from one, otherwise null. */
    default Snapshot snapshot() {
        return null;
    }

    /** Fingerprint of the snapshot contents, otherwise null. */
    default String snapshotFingerprint() {
        return null;
    }

    /** Fingerprint algorithm version, otherwise null. */
    default String snapshotFingerprintVersion() {
        return null;
    }

    /** Whether the workspace root exists and is usable; null means "unknown". */
    default Boolean workspaceReady() {
        return null;
    }

    /** Environment values as captured by the backend. */
    default Map<String, String> environment() {
        return Map.of();
    }

    /** Exposed port endpoints keyed by container port. */
    default Map<String, ExposedPortEndpoint> exposedPorts() {
        return Map.of();
    }

    /** Minimal implementation covering the manifest only. */
    static SandboxSessionState of(Manifest manifest) {
        return new Plain(manifest, null, null, null, null, Map.of(), Map.of());
    }

    /**
     * Straightforward implementation for backends that hold all fields in memory.
     *
     * @param manifest the resolved manifest
     * @param snapshot snapshot handle, or null
     * @param snapshotFingerprint snapshot fingerprint, or null
     * @param snapshotFingerprintVersion fingerprint version, or null
     * @param workspaceReady whether the workspace is ready, or null when unknown
     * @param environment environment values
     * @param exposedPorts resolved port endpoints
     */
    record Plain(
        Manifest manifest,
        Snapshot snapshot,
        String snapshotFingerprint,
        String snapshotFingerprintVersion,
        Boolean workspaceReady,
        Map<String, String> environment,
        Map<String, ExposedPortEndpoint> exposedPorts
    ) implements SandboxSessionState {

        public Plain {
            if (manifest == null) {
                throw new IllegalArgumentException("sandbox session state requires a manifest");
            }
            environment = environment == null ? Map.of() : Map.copyOf(environment);
            exposedPorts = exposedPorts == null ? Map.of() : Map.copyOf(exposedPorts);
        }
    }
}
