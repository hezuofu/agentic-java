package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExposedPortEndpoint;
import io.agenticbox.sandbox.session.ExposedPorts;
import io.agenticbox.sandbox.session.SandboxSessionState;
import io.agenticbox.sandbox.snapshot.Snapshot;
import io.agenticbox.sandbox.snapshot.SnapshotSpec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Session state for a unix-local sandbox. Mirrors {@code UnixLocalSandboxSessionState} in
 * {@code sandboxes/unixLocal.ts}: the manifest plus the host workspace path, its ownership flag, the
 * resolved environment, the snapshot spec/handle and the ports the client was configured to expose.
 *
 * <p>{@link #workspaceReady()} is not stored here because the TypeScript state does not declare it;
 * the base interface leaves it unknown, and callers that care whether the workspace exists check the
 * filesystem.</p>
 *
 * @param manifest the resolved manifest this session was created from
 * @param workspaceRootPath host directory backing the sandbox workspace
 * @param workspaceRootOwned whether this client created the workspace directory
 * @param environment resolved environment values
 * @param snapshotSpec snapshot specification, or null
 * @param snapshot concrete snapshot the workspace was restored from, or null
 * @param snapshotFingerprint fingerprint of the snapshot contents, or null
 * @param snapshotFingerprintVersion fingerprint algorithm version, or null
 * @param configuredExposedPorts ports the client is allowed to expose
 * @param exposedPorts resolved port endpoints keyed by container port
 */
public record UnixLocalSandboxSessionState(
        Manifest manifest,
        Path workspaceRootPath,
        boolean workspaceRootOwned,
        Map<String, String> environment,
        SnapshotSpec snapshotSpec,
        Snapshot snapshot,
        String snapshotFingerprint,
        String snapshotFingerprintVersion,
        List<Integer> configuredExposedPorts,
        Map<String, ExposedPortEndpoint> exposedPorts
) implements SandboxSessionState {

    public UnixLocalSandboxSessionState {
        if (manifest == null) {
            throw new IllegalArgumentException("unix-local session state requires a manifest");
        }
        if (workspaceRootPath == null) {
            throw new IllegalArgumentException("unix-local session state requires a workspace root path");
        }
        environment = environment == null ? Map.of() : Map.copyOf(environment);
        configuredExposedPorts = configuredExposedPorts == null
                ? List.of()
                : List.copyOf(configuredExposedPorts);
        exposedPorts = exposedPorts == null ? Map.of() : Map.copyOf(exposedPorts);
    }

    /** Creates the state the client builds for a freshly materialized workspace. */
    public static UnixLocalSandboxSessionState created(Manifest manifest, Path workspaceRootPath,
                                                       Map<String, String> environment,
                                                       SnapshotSpec snapshotSpec,
                                                       List<Integer> configuredExposedPorts) {
        return new UnixLocalSandboxSessionState(manifest, workspaceRootPath, true, environment,
                snapshotSpec, null, null, null, configuredExposedPorts, Map.of());
    }

    /** Returns a copy pointing at a new workspace, mirroring the restore path's spread. */
    public UnixLocalSandboxSessionState withWorkspace(Path newWorkspaceRootPath, boolean owned) {
        return new UnixLocalSandboxSessionState(manifest, newWorkspaceRootPath, owned, environment,
                snapshotSpec, snapshot, snapshotFingerprint, snapshotFingerprintVersion,
                configuredExposedPorts, exposedPorts);
    }

    /** Returns a copy with the snapshot fields replaced. */
    public UnixLocalSandboxSessionState withSnapshot(Snapshot newSnapshot, String fingerprint,
                                                     String fingerprintVersion) {
        return new UnixLocalSandboxSessionState(manifest, workspaceRootPath, workspaceRootOwned,
                environment, snapshotSpec, newSnapshot, fingerprint, fingerprintVersion,
                configuredExposedPorts, exposedPorts);
    }

    /** Normalises an exposed-port list the way {@code normalizeExposedPorts} does. */
    public static List<Integer> normalizeExposedPorts(List<Integer> ports) {
        if (ports == null || ports.isEmpty()) {
            return List.of();
        }
        List<Integer> normalized = new ArrayList<>(ports.size());
        for (Integer port : ports) {
            if (port == null) {
                throw new IllegalArgumentException("exposed port must not be null");
            }
            int checked = ExposedPorts.normalize(port);
            if (!normalized.contains(checked)) {
                normalized.add(checked);
            }
        }
        return List.copyOf(normalized);
    }
}
