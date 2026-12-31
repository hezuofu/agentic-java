package io.agenticbox.sandbox.client;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.local.LocalWorkspaceMaterializer;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.session.ExposedPortEndpoint;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.shared.SandboxEnvironment;
import io.agenticbox.sandbox.snapshot.LocalSandboxSnapshot;
import io.agenticbox.sandbox.snapshot.LocalSandboxSnapshotSpec;
import io.agenticbox.sandbox.snapshot.LocalSnapshot;
import io.agenticbox.sandbox.snapshot.LocalSnapshotSpec;
import io.agenticbox.sandbox.snapshot.LocalSnapshots;
import io.agenticbox.sandbox.snapshot.RemoteSnapshot;
import io.agenticbox.sandbox.snapshot.Snapshot;
import io.agenticbox.sandbox.snapshot.SnapshotSpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unix-local sandbox client. Mirrors {@code UnixLocalSandboxClient} in
 * {@code sandboxes/unixLocal.ts}.
 *
 * <p>{@link #createWithState} performs what the TypeScript {@code create()} does: merge options,
 * validate mount credential boundaries, create a host workspace directory, materialize the manifest
 * into it, resolve the environment, normalize the configured ports, and hand back both the session
 * state and the live session.</p>
 *
 * <p>{@link #resume}, {@link #serializeSessionState} and {@link #deserializeSessionState} follow the
 * TypeScript flow on top of {@link LocalSnapshots}: snapshot persistence, workspace reuse detection
 * by fingerprint, and restore-with-mounts when the workspace is missing or stale.</p>
 *
 * <p>{@link #resume(SandboxResumeClient.ResumeArgs)} implements the runtime-level resume contract:
 * the persisted envelope is merged back into the record shape {@link #deserializeSessionState}
 * expects, mount credentials and path grants are re-bound against the current trusted manifest, and
 * the restored session reattaches (or restores) the workspace.</p>
 */
public final class UnixLocalSandboxClient implements SandboxClient, SandboxResumeClient {

    /** The backend id used by the TypeScript client. */
    public static final String BACKEND_ID = "unix_local";

    private final UnixLocalSandboxClientOptions options;

    public UnixLocalSandboxClient() {
        this(UnixLocalSandboxClientOptions.defaults());
    }

    public UnixLocalSandboxClient(UnixLocalSandboxClientOptions options) {
        this.options = options == null ? UnixLocalSandboxClientOptions.defaults() : options;
    }

    public UnixLocalSandboxClientOptions options() {
        return options;
    }

    @Override
    public String backendId() {
        return BACKEND_ID;
    }

    /** Mirrors {@code supportsDefaultOptions = true} on the reference's unix-local client. */
    @Override
    public boolean supportsDefaultOptions() {
        return true;
    }

    @Override
    public boolean canSerializeSessionState() {
        return true;
    }

    @Override
    public SandboxSession create(SandboxClientCreateArgs args) {
        return createWithState(args).session();
    }

    /** Result of {@link #createWithState}: the session state and the live session. */
    public record CreatedSession(UnixLocalSandboxSessionState state, SandboxSession session) {
    }

    /**
     * Creates the workspace and session, returning the state alongside it.
     *
     * @param args create arguments; {@code null} means an empty manifest, matching the TS default
     */
    public CreatedSession createWithState(SandboxClientCreateArgs args) {
        SandboxClientCreateArgs effective = args == null
                ? SandboxClientCreateArgs.of(Manifest.create())
                : args;
        NormalizedSandboxClientCreateArgs normalized = effective.normalize();
        UnixLocalSandboxClientOptions resolved = options.mergedWith(normalized.options(),
                normalized.snapshot(), normalized.concurrencyLimits(), normalized.archiveLimits());
        Manifest manifest = normalized.manifest();

        Path workspaceRoot;
        try {
            Path base = resolved.workspaceBaseDir() == null
                    ? Path.of(System.getProperty("java.io.tmpdir"))
                    : resolved.workspaceBaseDir();
            Files.createDirectories(base);
            workspaceRoot = Files.createTempDirectory(base, "openai-agents-sandbox-");
        } catch (IOException error) {
            throw new UserError("Failed to create the unix-local workspace: " + error.getMessage());
        }

        LocalWorkspaceMaterializer.Options materializeOptions = new LocalWorkspaceMaterializer.Options()
                .manifestRoot(manifest.root())
                .concurrencyLimits(resolved.concurrencyLimits())
                .localSourceBaseDir(resolved.workspaceBaseDir());
        UnixLocalFiles files = UnixLocalFiles.forWorkspace(workspaceRoot,
                resolved.fileIOProtection());
        files.withFileAccess(() -> LocalWorkspaceMaterializer.materializeManifest(
                manifest, workspaceRoot, materializeOptions));

        Map<String, String> environment = SandboxEnvironment.materializeStaticEnvironment(manifest);
        List<Integer> configuredPorts =
                UnixLocalSandboxSessionState.normalizeExposedPorts(resolved.exposedPorts());
        UnixLocalSandboxSessionState state = UnixLocalSandboxSessionState.created(manifest,
                workspaceRoot, environment, resolved.snapshot(), configuredPorts);
        SandboxSession session = UnixLocalSandbox.builder(workspaceRoot, manifest)
                .defaultShell(resolved.defaultShell())
                .pipePty(pipePtyEnabled(resolved))
                .build();
        return new CreatedSession(state, session);
    }

    /**
     * Resumes a session, mirroring the TypeScript {@code resume()}: reuse the existing workspace when
     * its fingerprint still matches, otherwise restore the snapshot and re-materialize the mounts.
     */
    public SandboxSession resume(UnixLocalSandboxSessionState state) {
        return resume(state, options.archiveLimits());
    }

    /**
     * Resumes a session with a call-level archive limit override, mirroring how the reference reads
     * {@code options.archiveLimits} at resume time and only falls back to the client's own limits
     * when the caller passes nothing.
     */
    public SandboxSession resume(UnixLocalSandboxSessionState state, SandboxArchiveLimits archiveLimits) {
        UnixLocalSandboxSessionState restored = restoreIfNeeded(state,
                archiveLimits == null ? options.archiveLimits() : archiveLimits);
        return UnixLocalSandbox.builder(restored.workspaceRootPath(), restored.manifest())
                .defaultShell(options.defaultShell())
                .pipePty(pipePtyEnabled(options))
                .build();
    }

    /**
     * Resumes a session from a persisted runtime envelope, mirroring the reference's
     * {@code resume(state, options)} path end to end.
     *
     * <p>The trusted manifest is authoritative: the persisted record's manifest is replaced with it
     * before mount credentials, path-grant host paths, and the environment are re-derived, so a
     * caller cannot widen scope by editing persisted state.</p>
     */
    @Override
    public SandboxSession resume(ResumeArgs args) {
        SandboxSessionStateEnvelope envelope = args == null ? null : args.state();
        if (envelope == null) {
            throw new UserError("sandbox session resume requires persisted state.");
        }
        if (!BACKEND_ID.equals(envelope.backendId())) {
            throw new UserError("UnixLocalSandboxClient cannot resume state for backend \""
                    + envelope.backendId() + "\".");
        }
        Manifest trusted = args.manifest() != null
                ? args.manifest()
                : ManifestRecords.deserialize(envelope.manifest());
        assertHostPathGrantsUnsupported(trusted);
        MountSecurity.validateMountCredentialBoundaries(trusted);

        Map<String, Object> record = stateRecordWithEnvelopeFields(envelope, trusted);
        MountSecurity.assertMountCredentialsRebound(record, trusted);

        UnixLocalSandboxSessionState state = deserializeSessionState(record);
        UnixLocalSandboxClientOptions callOptions =
                args.clientOptions() instanceof UnixLocalSandboxClientOptions typed ? typed : null;
        if (callOptions != null && callOptions.fileIOProtection() != null) {
            // A call-level policy still has to satisfy the backend's contract before any host IO.
            UnixLocalFiles.forWorkspace(state.workspaceRootPath(), callOptions.fileIOProtection());
        }
        return resume(state, args.archiveLimits());
    }

    /**
     * Rebuilds the record {@link #deserializeSessionState} reads from a runtime envelope: backend-
     * private state plus the envelope's first-class fields and the trusted manifest.
     */
    public static Map<String, Object> stateRecordWithEnvelopeFields(
            SandboxSessionStateEnvelope envelope, Manifest trustedManifest) {
        Map<String, Object> record = new LinkedHashMap<>(
                SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields(
                        envelope.backendId(), envelope.providerState()));
        ManifestRecords.SerializedManifest serialized =
                ManifestRecords.serialize(trustedManifest);
        record.putAll(MountCredentialSanitizer.serializeRedactionMetadata(
                new LinkedHashMap<>(Map.of("credentialPaths", serialized.credentialPaths()))));
        record.put("manifest", serialized.record());
        if (envelope.snapshot() != null) {
            record.put("snapshot", envelope.snapshot());
        }
        if (envelope.snapshotFingerprint() != null) {
            record.put("snapshotFingerprint", envelope.snapshotFingerprint());
        }
        if (envelope.snapshotFingerprintVersion() != null) {
            record.put("snapshotFingerprintVersion", envelope.snapshotFingerprintVersion());
        }
        record.put("workspaceReady", envelope.workspaceReady());
        if (envelope.exposedPorts() != null && !envelope.exposedPorts().isEmpty()) {
            record.put("exposedPorts", serializeExposedPorts(envelope.exposedPorts()));
        }
        return record;
    }

    /** Same as {@link #resume} but returns the restored state too. */
    public CreatedSession resumeWithState(UnixLocalSandboxSessionState state) {
        UnixLocalSandboxSessionState restored = restoreIfNeeded(state, options.archiveLimits());
        SandboxSession session = UnixLocalSandbox.builder(restored.workspaceRootPath(),
                restored.manifest()).defaultShell(options.defaultShell())
                .pipePty(pipePtyEnabled(options)).build();
        return new CreatedSession(restored, session);
    }

    /**
     * Wraps a serialized session record into the runtime envelope: first-class envelope fields are
     * lifted out and everything else stays as backend-private provider state. Mirrors
     * {@code toSessionStateEnvelope} in {@code sandbox/runtime/sessionState.ts}.
     */
    public SandboxSessionStateEnvelope sessionStateEnvelope(UnixLocalSandboxSessionState state) {
        Map<String, Object> record = new LinkedHashMap<>(serializeSessionState(state));
        @SuppressWarnings("unchecked")
        Map<String, Object> manifestRecord = record.get("manifest") instanceof Map<?, ?> manifestMap
                ? (Map<String, Object>) manifestMap
                : Map.of();
        Map<String, ExposedPortEndpoint> exposedPorts = new LinkedHashMap<>();
        if (record.get("exposedPorts") instanceof Map<?, ?> ports) {
            for (Map.Entry<?, ?> port : ports.entrySet()) {
                if (port.getValue() instanceof Map<?, ?> endpoint) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> endpointMap = (Map<String, Object>) endpoint;
                    exposedPorts.put(String.valueOf(port.getKey()),
                        ExposedPortEndpoint.fromJson(endpointMap));
                }
            }
        }
        Map<String, Object> providerState = new LinkedHashMap<>(record);
        providerState.remove("manifest");
        providerState.remove("snapshot");
        providerState.remove("snapshotFingerprint");
        providerState.remove("snapshotFingerprintVersion");
        providerState.remove("exposedPorts");
        return new SandboxSessionStateEnvelope(
            io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT,
            backendId(),
            false,
            manifestRecord,
            record.get("snapshot"),
            record.get("snapshotFingerprint") instanceof String fingerprint ? fingerprint : null,
            record.get("snapshotFingerprintVersion") instanceof String version ? version : null,
            Files.isDirectory(state.workspaceRootPath()),
            exposedPorts,
            providerState
        );
    }

    /**
     * {@inheritDoc}
     *
     * <p>The resolved environment and snapshot specification come from the trusted manifest and the
     * client options, and the workspace path from the live session, so the envelope describes the
     * real session rather than a fabricated one.
     */
    @Override
    public SandboxSessionStateEnvelope stateEnvelope(SandboxSession session, Manifest manifest) {
        if (!(session instanceof UnixLocalSandbox local) || manifest == null) {
            return null;
        }
        UnixLocalSandboxSessionState state = UnixLocalSandboxSessionState.created(
            manifest,
            local.workspaceRoot(),
            manifest.resolveEnvironment(Map.of()),
            options.snapshot(),
            List.of()
        );
        return sessionStateEnvelope(state);
    }

    /**
     * Persists a snapshot for the state and returns the serialized record, mirroring
     * {@code serializeSessionState}.
     */
    public Map<String, Object> serializeSessionState(UnixLocalSandboxSessionState state) {
        assertHostPathGrantsUnsupported(state.manifest());
        SnapshotSpec snapshotSpec = state.snapshotSpec() != null ? state.snapshotSpec() : options.snapshot();
        LocalSnapshots.State snapshotState = localSnapshotsState(state, snapshotSpec);

        UnixLocalFiles files = UnixLocalFiles.forWorkspace(state.workspaceRootPath(),
                options.fileIOProtection());
        LocalSnapshots.PersistResult persisted = files.withFileAccess(
                () -> LocalSnapshots.persistLocalSnapshot(
                        "UnixLocalSandboxClient", snapshotState, snapshotSpec, LocalSnapshots.DIRECT));

        Map<String, Object> serialized = new LinkedHashMap<>();
        ManifestRecords.SerializedManifest serializedManifest = ManifestRecords.serialize(state.manifest());
        serialized.putAll(io.agenticbox.sandbox.mount.MountCredentialSanitizer.serializeRedactionMetadata(
                new LinkedHashMap<>(Map.of("credentialPaths", serializedManifest.credentialPaths()))));
        serialized.put("manifest", serializedManifest.record());
        serialized.put("workspaceRootPath", state.workspaceRootPath().toString());
        serialized.put("workspaceRootOwned", state.workspaceRootOwned());
        serialized.put("environment", SandboxEnvironment.serializeRuntimeEnvironmentForPersistence(
                state.manifest(), state.environment()));
        serialized.put("snapshotSpec", LocalSnapshots.serializeLocalSnapshotSpec(
                snapshotSpec instanceof LocalSandboxSnapshotSpec local ? local : null));
        serialized.put("snapshot", serializeSnapshot(persisted.snapshot()));
        serialized.put("snapshotFingerprint",
                persisted.fingerprint() == null ? null : persisted.fingerprint().fingerprint());
        serialized.put("snapshotFingerprintVersion",
                persisted.fingerprint() == null ? null : persisted.fingerprint().version());
        serialized.put("configuredExposedPorts", new ArrayList<>(state.configuredExposedPorts()));
        serialized.put("exposedPorts", serializeExposedPorts(state.exposedPorts()));
        return serialized;
    }

    /**
     * Rebuilds state from a serialized record, mirroring {@code deserializeSessionState}.
     */
    public UnixLocalSandboxSessionState deserializeSessionState(Map<String, Object> state) {
        Map<String, Object> record = state == null ? Map.of() : state;
        @SuppressWarnings("unchecked")
        Map<String, Object> manifestRecord = record.get("manifest") instanceof Map<?, ?> map
                ? (Map<String, Object>) map
                : Map.of();
        Manifest manifest = ManifestRecords.deserialize(manifestRecord);

        Map<String, String> persistedEnvironment = readStringMap(record.get("environment"));
        Map<String, String> runtimeEnvironment = new LinkedHashMap<>();
        persistedEnvironment.forEach((key, value) -> {
            if (!manifest.environment().containsKey(key)) {
                runtimeEnvironment.put(key, value);
            }
        });
        Map<String, String> environment = new LinkedHashMap<>(runtimeEnvironment);
        environment.putAll(SandboxEnvironment.rehydratePersistedEnvironmentForRuntime(
                manifest, persistedEnvironment, Map.of()));

        LocalSandboxSnapshotSpec configuredSnapshot =
                options.snapshot() instanceof LocalSandboxSnapshotSpec spec ? spec : null;
        LocalSandboxSnapshotSpec snapshotSpec = LocalSnapshots.rehydrateLocalSnapshotSpec(
                record.get("snapshotSpec"), configuredSnapshot);

        Object workspaceRootPath = record.get("workspaceRootPath");
        if (!(workspaceRootPath instanceof String root) || root.isBlank()) {
            throw new UserError("Serialized unix-local sandbox state is missing workspaceRootPath.");
        }

        List<Integer> configuredPorts = readPortList(record.get("configuredExposedPorts"));

        return new UnixLocalSandboxSessionState(manifest, Path.of(root),
                Boolean.TRUE.equals(record.get("workspaceRootOwned")), environment,
                snapshotSpec, readSnapshot(record.get("snapshot")),
                readOptionalString(record.get("snapshotFingerprint"),
                        record.get("snapshot_fingerprint")),
                readOptionalString(record.get("snapshotFingerprintVersion"),
                        record.get("snapshot_fingerprint_version")),
                configuredPorts, readExposedPorts(record.get("exposedPorts")));
    }

    // --- internals ---------------------------------------------------------------

    private UnixLocalSandboxSessionState restoreIfNeeded(UnixLocalSandboxSessionState state,
                                                         io.agenticbox.sandbox.archive.SandboxArchiveLimits archiveLimits) {
        Path workspaceRootPath = state.workspaceRootPath();
        if (Files.exists(workspaceRootPath)) {
            LocalSnapshots.State snapshotState = localSnapshotsState(state, state.snapshotSpec());
            if (LocalSnapshots.canReuseLocalSnapshotWorkspace(snapshotState)) {
                return state;
            }
            if (LocalSnapshots.localSnapshotIsRestorable(snapshotState)) {
                return restoreSnapshotAndMounts(state, workspaceRootPath, archiveLimits);
            }
            return state;
        }

        LocalSnapshots.State snapshotState = localSnapshotsState(state, state.snapshotSpec());
        if (!LocalSnapshots.localSnapshotIsRestorable(snapshotState)) {
            throw new UserError("UnixLocal sandbox workspace is unavailable and no local snapshot could be restored.");
        }

        Path base = options.workspaceBaseDir() == null
                ? Path.of(System.getProperty("java.io.tmpdir"))
                : options.workspaceBaseDir();
        Path freshWorkspace;
        try {
            Files.createDirectories(base);
            freshWorkspace = Files.createTempDirectory(base, "openai-agents-sandbox-");
        } catch (IOException error) {
            throw new UserError("Failed to create the unix-local workspace: " + error.getMessage());
        }

        return restoreSnapshotAndMounts(state.withWorkspace(freshWorkspace, true), freshWorkspace,
                archiveLimits);
    }

    private UnixLocalSandboxSessionState restoreSnapshotAndMounts(UnixLocalSandboxSessionState state,
                                                                  Path workspaceRootPath,
                                                                  io.agenticbox.sandbox.archive.SandboxArchiveLimits archiveLimits) {
        return UnixLocalFiles.forWorkspace(workspaceRootPath, options.fileIOProtection())
                .withFileAccess(() -> restoreSnapshotAndMountsUnderLock(state, workspaceRootPath,
                        archiveLimits));
    }

    private UnixLocalSandboxSessionState restoreSnapshotAndMountsUnderLock(
            UnixLocalSandboxSessionState state, Path workspaceRootPath,
            io.agenticbox.sandbox.archive.SandboxArchiveLimits archiveLimits) {
        LocalSnapshots.State restored = LocalSnapshots.restoreLocalSnapshotToWorkspace(
                localSnapshotsState(state, state.snapshotSpec()), workspaceRootPath, archiveLimits);
        UnixLocalSandboxSessionState restoredState = state
                .withWorkspace(restored.workspaceRootPath(), state.workspaceRootOwned())
                .withSnapshot(restored.snapshot(), restored.snapshotFingerprint(),
                        restored.snapshotFingerprintVersion());
        // Restore sticky intent before mounts can expose host-owned directories.
        LocalWorkspaceMaterializer.restoreStickyPermissions(restoredState.manifest(),
                restoredState.workspaceRootPath());
        LocalWorkspaceMaterializer.materializeManifestMounts(restoredState.manifest(),
                restoredState.workspaceRootPath(), new LocalWorkspaceMaterializer.Options()
                        .manifestRoot(restoredState.manifest().root())
                        .localSourceBaseDir(options.workspaceBaseDir()));
        return restoredState;
    }

    /**
     * Reads the JVM-only {@code pipePty} switch out of the untyped option tail. The reference has
     * no such key because node-pty is always available there; here interactive sessions are opt-in.
     */
    private static boolean pipePtyEnabled(UnixLocalSandboxClientOptions clientOptions) {
        Object value = clientOptions.extra().get("pipePty");
        return value instanceof Boolean flag && flag;
    }

    private static LocalSnapshots.State localSnapshotsState(UnixLocalSandboxSessionState state,
                                                            SnapshotSpec snapshotSpec) {
        return new LocalSnapshots.State(state.workspaceRootPath(), state.manifest(),
                java.util.Set.of(), snapshotSpec, state.snapshot(), state.snapshotFingerprint(),
                state.snapshotFingerprintVersion());
    }

    private static Map<String, Object> serializeSnapshot(Snapshot snapshot) {
        if (snapshot == null) {
            return null;
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("id", snapshot.id());
        record.put("type", snapshot.type());
        if (snapshot instanceof LocalSnapshot local) {
            record.put("path", local.path());
        }
        if (snapshot instanceof RemoteSnapshot remote && remote.metadata() != null) {
            record.put("metadata", new LinkedHashMap<>(remote.metadata()));
        }
        return record;
    }

    private static Snapshot readSnapshot(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        Object id = map.get("id");
        if (!(id instanceof String snapshotId) || snapshotId.isBlank()) {
            return null;
        }
        if ("remote".equals(map.get("type"))) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            if (map.get("metadata") instanceof Map<?, ?> rawMetadata) {
                rawMetadata.forEach((key, entryValue) -> {
                    if (key instanceof String text) {
                        metadata.put(text, entryValue);
                    }
                });
            }
            return new RemoteSnapshot(snapshotId, metadata.isEmpty() ? null : metadata);
        }
        Object path = map.get("path");
        if (!(path instanceof String snapshotPath) || snapshotPath.isBlank()) {
            return null;
        }
        return new LocalSnapshot(snapshotId, snapshotPath);
    }

    private static Map<String, Object> serializeExposedPorts(Map<String, ExposedPortEndpoint> ports) {
        if (ports == null) {
            return null;
        }
        Map<String, Object> record = new LinkedHashMap<>();
        ports.forEach((key, endpoint) -> record.put(key, endpoint == null ? null : endpoint.toJson()));
        return record;
    }

    private static Map<String, ExposedPortEndpoint> readExposedPorts(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, ExposedPortEndpoint> ports = new LinkedHashMap<>();
        map.forEach((key, entry) -> {
            if (key instanceof String text && entry instanceof Map<?, ?> endpoint) {
                Object host = endpoint.get("host");
                Object port = endpoint.get("port");
                if (host instanceof String hostText && port instanceof Number portNumber) {
                    Object tls = endpoint.get("tls");
                    Object query = endpoint.get("query");
                    ports.put(text, new ExposedPortEndpoint(hostText, portNumber.intValue(),
                            tls instanceof Boolean flag ? flag : null,
                            query instanceof String queryText ? queryText : null));
                }
            }
        });
        return ports;
    }

    private static List<Integer> readPortList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Integer> ports = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (entry instanceof Number number) {
                ports.add(number.intValue());
            }
        }
        return UnixLocalSandboxSessionState.normalizeExposedPorts(ports);
    }

    private static String readOptionalString(Object primary, Object fallback) {
        if (primary instanceof String text && !text.isBlank()) {
            return text;
        }
        if (fallback instanceof String text && !text.isBlank()) {
            return text;
        }
        return null;
    }

    private static Map<String, String> readStringMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        map.forEach((key, entry) -> {
            if (key instanceof String text && entry instanceof String entryText) {
                result.put(text, entryText);
            }
        });
        return result;
    }

    /** Mirrors {@code assertUnixLocalHostPathGrantsUnsupported}. */
    private static void assertHostPathGrantsUnsupported(Manifest manifest) {
        for (io.agenticbox.sandbox.pathgrants.SandboxPathGrant grant : manifest.extraPathGrants()) {
            if (grant == null || grant.hostPath() == null) {
                continue;
            }
            throw new io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError(
                    "UnixLocalSandboxClient does not support path grant hostPath for \"" + grant.path()
                            + "\". Omit hostPath when the host and sandbox paths are the same, or use"
                            + " DockerSandboxClient when they differ.");
        }
    }

    /** Only used by tests to confirm the presence probe semantics of the restore path. */
    static boolean workspaceExists(Path path) {
        return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
    }
}



