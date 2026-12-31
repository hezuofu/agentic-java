package io.agenticbox.sandbox.snapshot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.archive.ArchiveLimits;
import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.archive.WorkspaceArchive;
import io.agenticbox.sandbox.error.SandboxSnapshotNotRestorableError;
import io.agenticbox.sandbox.fs.SnapshotFilesystem;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Local snapshot persistence, reuse detection and restore, mirroring
 * {@code packages/agentic/src/sandbox/sandboxes/shared/localSnapshots.ts}.
 *
 * <p>The TypeScript state object is mutated in place ({@code state.snapshot},
 * {@code state.snapshotFingerprint}, ...). The JVM session state is an immutable
 * record, so every operation here takes a {@link State} view and returns the
 * values the caller should write back; {@link #withSnapshot} and
 * {@link #withFingerprint} are the small adapters for that.
 */
public final class LocalSnapshots {
    private LocalSnapshots() {}

    /** Mirrors {@code LOCAL_SNAPSHOT_FINGERPRINT_VERSION}. */
    public static final String LOCAL_SNAPSHOT_FINGERPRINT_VERSION = "workspace_tree_sha256_v1";

    /** Environment override honoured by {@link #defaultLocalSnapshotBaseDir()}. */
    public static final String SNAPSHOT_DIR_ENV = "OPENAI_AGENTS_SANDBOX_SNAPSHOT_DIR";

    private static final ObjectMapper STABLE_MAPPER = new ObjectMapper()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private static final Object DEFAULT_SNAPSHOT_BASE_DIR_LOCK = new Object();

    /** Content hash of the durable workspace tree plus the persisted manifest. */
    public record Fingerprint(String fingerprint, String version) {
        public Fingerprint {
            Objects.requireNonNull(fingerprint, "fingerprint");
        }
    }

    /** The immutable view of the snapshot-related fields of a session state. */
    public record State(Path workspaceRootPath, Manifest manifest,
                        Set<String> snapshotExcludedPaths, SnapshotSpec snapshotSpec,
                        Snapshot snapshot, String snapshotFingerprint,
                        String snapshotFingerprintVersion) {
        public State {
            Objects.requireNonNull(workspaceRootPath, "workspaceRootPath");
            Objects.requireNonNull(manifest, "manifest");
            snapshotExcludedPaths = snapshotExcludedPaths == null
                    ? Set.of()
                    : Set.copyOf(new LinkedHashSet<>(snapshotExcludedPaths));
        }

        public State withWorkspaceRootPath(Path value) {
            return new State(value, manifest, snapshotExcludedPaths, snapshotSpec, snapshot,
                    snapshotFingerprint, snapshotFingerprintVersion);
        }

        public State withSnapshot(Snapshot value) {
            return new State(workspaceRootPath, manifest, snapshotExcludedPaths, snapshotSpec, value,
                    snapshotFingerprint, snapshotFingerprintVersion);
        }

        public State withSnapshotSpec(SnapshotSpec value) {
            return new State(workspaceRootPath, manifest, snapshotExcludedPaths, value, snapshot,
                    snapshotFingerprint, snapshotFingerprintVersion);
        }

        public State withFingerprint(Fingerprint value) {
            return new State(workspaceRootPath, manifest, snapshotExcludedPaths, snapshotSpec, snapshot,
                    value == null ? null : value.fingerprint(),
                    value == null ? null : value.version());
        }

        public State withExcludedPaths(Set<String> paths) {
            return new State(workspaceRootPath, manifest, paths, snapshotSpec, snapshot,
                    snapshotFingerprint, snapshotFingerprintVersion);
        }
    }

    /** The snapshot and fingerprint a persist call produced. */
    public record PersistResult(Snapshot snapshot, Fingerprint fingerprint) {
    }

    /**
     * Serializes filesystem access around a capture, mirroring the
     * {@code capture()} callback TypeScript threads through {@code persistLocalSnapshot}.
     */
    @FunctionalInterface
    public interface Capture {
        <T> T capture(Callable<T> operation) throws Exception;
    }

    /** The pass-through capture used when no file-access lock is needed. */
    public static final Capture DIRECT = new Capture() {
        @Override
        public <T> T capture(Callable<T> operation) throws Exception {
            return operation.call();
        }
    };

    /** A capture that runs the operation while holding {@code lock}. */
    public static Capture locked(ReentrantLock lock) {
        return new Capture() {
            @Override
            public <T> T capture(Callable<T> operation) throws Exception {
                lock.lock();
                try {
                    return operation.call();
                } finally {
                    lock.unlock();
                }
            }
        };
    }

    // --- creation / persistence ---------------------------------------------------

    /** Mirrors {@code createLocalSnapshot}. */
    public static LocalSnapshot createLocalSnapshot(State state, LocalSnapshotSpec spec) {
        Path snapshotPath = mkdtempForSnapshot(spec);
        copyDirectory(state.workspaceRootPath(), snapshotPath, localSnapshotExcludedPaths(state));
        return new LocalSnapshot(UUID.randomUUID().toString(), snapshotPath.toString());
    }

    /** Mirrors {@code persistLocalSnapshot}. */
    public static PersistResult persistLocalSnapshot(String providerName, State state, SnapshotSpec spec,
                                                     Capture capture) {
        Capture effectiveCapture = capture == null ? DIRECT : capture;
        if (NoopSnapshotSpec.isNoop(spec)) {
            replaceLocalSnapshot(state, null);
            return new PersistResult(null, null);
        }
        if (spec instanceof RemoteSnapshotSpec remoteSpec) {
            PersistResult remoteResult = runUnchecked(() -> effectiveCapture.capture(() -> {
                Fingerprint fingerprint = computeLocalSnapshotFingerprint(state);
                byte[] data = WorkspaceArchive.create(state.workspaceRootPath(),
                        localSnapshotExcludedPaths(state));
                RemoteSnapshotStore.SaveResult saved = remoteSpec.store().save(data, remoteSpec.id(),
                        remoteSpec.metadata());
                RemoteSnapshot snapshot = new RemoteSnapshot(saved.id(), saved.metadata());
                return new PersistResult(snapshot, fingerprint);
            }));
            replaceLocalSnapshot(state, remoteResult.snapshot());
            return remoteResult;
        }
        if (spec != null && !"local".equals(spec.type())) {
            throw new UserError(providerName + " does not support snapshot specs of type \"" + spec.type() + "\".");
        }

        LocalSnapshotSpec localSpec = spec instanceof LocalSnapshotSpec value ? value : null;
        PersistResult localResult = runUnchecked(() -> effectiveCapture.capture(() -> {
            Fingerprint fingerprint = computeLocalSnapshotFingerprint(state);
            LocalSnapshot snapshot = createLocalSnapshot(state, localSpec);
            return new PersistResult(snapshot, fingerprint);
        }));
        replaceLocalSnapshot(state, localResult.snapshot());
        return localResult;
    }

    /**
     * Mirrors {@code replaceLocalSnapshot}: deletes the previous snapshot's own
     * files once it is replaced. A snapshot whose path is the workspace root is
     * never deleted.
     */
    public static void replaceLocalSnapshot(State state, Snapshot next) {
        Snapshot previous = state.snapshot();
        if (previous instanceof LocalSnapshot previousLocal
                && previousLocal.path() != null
                && !previousLocal.path().equals(next == null ? null
                        : next instanceof LocalSnapshot nextLocal ? nextLocal.path() : null)
                && !Paths.get(previousLocal.path()).equals(state.workspaceRootPath())) {
            deleteRecursivelyQuietly(Paths.get(previousLocal.path()));
        }
        if (previous instanceof RemoteSnapshot previousRemote
                && (next == null || !previousRemote.id().equals(next.id()))) {
            RemoteSnapshotStore store = remoteSnapshotStoreFromSpec(state);
            if (store != null) {
                try {
                    store.delete(previousRemote.id());
                } catch (RuntimeException ignored) {
                    // Mirrors `store.delete?.(...).catch(() => undefined)`.
                }
            }
        }
    }

    // --- spec (de)serialization ---------------------------------------------------

    /** Mirrors {@code serializeLocalSnapshotSpec}. */
    public static Map<String, Object> serializeLocalSnapshotSpec(LocalSandboxSnapshotSpec spec) {
        if (spec == null) {
            return null;
        }
        Map<String, Object> record = new LinkedHashMap<>();
        if (spec instanceof RemoteSnapshotSpec remote) {
            record.put("type", "remote");
            if (remote.id() != null) {
                record.put("id", remote.id());
            }
            if (remote.metadata() != null) {
                record.put("metadata", new LinkedHashMap<>(remote.metadata()));
            }
            return record;
        }
        if (spec instanceof LocalSnapshotSpec local) {
            record.put("type", "local");
            if (local.baseDir() != null) {
                record.put("baseDir", local.baseDir());
            }
            return record;
        }
        record.put("type", spec.type());
        return record;
    }

    /**
     * Mirrors {@code rehydrateLocalSnapshotSpec}: persisted state keeps only
     * lookup fields, so a remote spec reattaches the live configured store.
     */
    public static LocalSandboxSnapshotSpec rehydrateLocalSnapshotSpec(Object serialized,
                                                                     LocalSandboxSnapshotSpec configured) {
        if (!(serialized instanceof Map<?, ?> raw)) {
            if (serialized == null) {
                return null;
            }
            // Already a live spec (callers may pass one straight through).
            return serialized instanceof LocalSandboxSnapshotSpec spec ? spec : null;
        }
        Object type = raw.get("type");
        if (!"remote".equals(type)) {
            if (!(type instanceof String text)) {
                return null;
            }
            if ("local".equals(text)) {
                Object baseDir = raw.get("baseDir");
                return new LocalSnapshotSpec(baseDir instanceof String value ? value : null);
            }
            if ("noop".equals(text)) {
                return NoopSnapshotSpec.instance();
            }
            return null;
        }
        if (raw.get("store") instanceof RemoteSnapshotStore store) {
            Map<String, Object> metadata = mapOrNull(raw.get("metadata"));
            String id = raw.get("id") instanceof String value ? value : null;
            return new RemoteSnapshotSpec(id, store, metadata);
        }
        if (!(configured instanceof RemoteSnapshotSpec configuredRemote)) {
            return null;
        }
        String id = raw.get("id") instanceof String value ? value : configuredRemote.id();
        Map<String, Object> metadata = mapOrNull(raw.get("metadata"));
        Map<String, Object> effectiveMetadata = metadata != null ? metadata : configuredRemote.metadata();
        return new RemoteSnapshotSpec(id, configuredRemote.store(), effectiveMetadata);
    }

    // --- reuse / restorability ----------------------------------------------------

    /** Mirrors {@code canReuseLocalSnapshotWorkspace}. */
    public static boolean canReuseLocalSnapshotWorkspace(State state) {
        if (!localSnapshotIsRestorable(state)) {
            return true;
        }
        String storedFingerprint = state.snapshotFingerprint();
        String storedVersion = state.snapshotFingerprintVersion();
        if (storedFingerprint == null || !LOCAL_SNAPSHOT_FINGERPRINT_VERSION.equals(storedVersion)) {
            return false;
        }
        Fingerprint current;
        try {
            current = computeLocalSnapshotFingerprint(state);
        } catch (RuntimeException exception) {
            return false;
        }
        return current != null && current.fingerprint().equals(storedFingerprint)
                && current.version().equals(storedVersion);
    }

    /** Mirrors {@code localSnapshotIsRestorable}. */
    public static boolean localSnapshotIsRestorable(State state) {
        if (state.snapshot() instanceof RemoteSnapshot remote) {
            RemoteSnapshotStore store = remoteSnapshotStoreFromSpec(state);
            if (store == null) {
                return false;
            }
            try {
                return store.exists(remote.id());
            } catch (RuntimeException exception) {
                return false;
            }
        }
        return state.snapshot() instanceof LocalSnapshot local
                && Files.exists(Paths.get(local.path()), LinkOption.NOFOLLOW_LINKS);
    }

    /** Mirrors {@code restoreLocalSnapshotToWorkspace}. */
    public static State restoreLocalSnapshotToWorkspace(State state, Path workspaceRootPath,
                                                        SandboxArchiveLimits archiveLimits) {
        if (!localSnapshotIsRestorable(state)) {
            throw new SandboxSnapshotNotRestorableError("No local snapshot is available to restore.", Map.of());
        }

        if (state.snapshot() instanceof RemoteSnapshot remote) {
            RemoteSnapshotStore store = remoteSnapshotStoreFromSpec(state);
            if (store == null) {
                throw new UserError("No remote snapshot store is available to restore.");
            }
            RemoteSnapshotStore.LoadResult restored = store.load(remote.id());
            try {
                WorkspaceArchive.restore(restored.data(), workspaceRootPath, ArchiveLimits.resolve(archiveLimits));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        } else if (state.snapshot() instanceof LocalSnapshot local) {
            replaceDirectoryContents(Paths.get(local.path()), workspaceRootPath);
        }

        State moved = state.withWorkspaceRootPath(workspaceRootPath);
        Fingerprint fingerprint;
        try {
            fingerprint = computeLocalSnapshotFingerprint(moved);
        } catch (RuntimeException exception) {
            fingerprint = null;
        }
        return moved.withFingerprint(fingerprint);
    }

    // --- fingerprint --------------------------------------------------------------

    /**
     * Mirrors {@code computeLocalSnapshotFingerprint}: length-delimited sha256
     * frames over the persisted manifest and the durable workspace tree.
     */
    public static Fingerprint computeLocalSnapshotFingerprint(State state) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required for sandbox snapshot fingerprints", exception);
        }
        appendHashFrame(digest, "version", LOCAL_SNAPSHOT_FINGERPRINT_VERSION);
        appendHashFrame(digest, "manifest", stableManifestJson(state.manifest()));
        hashDirectory(digest, state.workspaceRootPath(), localSnapshotExcludedPaths(state), "", null);
        return new Fingerprint(hex(digest.digest()), LOCAL_SNAPSHOT_FINGERPRINT_VERSION);
    }

    /** The logical paths excluded from snapshots: manifest ephemerals plus caller extras. */
    public static Set<String> localSnapshotExcludedPaths(State state) {
        Set<String> paths = new LinkedHashSet<>(state.manifest().ephemeralPersistencePaths());
        paths.addAll(state.snapshotExcludedPaths());
        return paths;
    }

    // --- directory copy -----------------------------------------------------------

    /** Mirrors {@code copyDirectory}. */
    public static void copyDirectory(Path sourceRoot, Path destinationRoot, Set<String> excludedLogicalPaths) {
        copyDirectory(sourceRoot, destinationRoot, excludedLogicalPaths, "", null, destinationRoot);
    }

    private static void copyDirectory(Path sourceRoot, Path destinationRoot, Set<String> excludedLogicalPaths,
                                      String currentRelativePath, Object expectedSourceFileKey,
                                      Path destinationRootPath) {
        List<String> entries = SnapshotFilesystem.readStableSnapshotDirectoryEntries(sourceRoot, expectedSourceFileKey);
        SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRootPath, destinationRoot);
        createDirectories(destinationRoot);
        SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRootPath, destinationRoot);
        for (String name : entries) {
            String relativePath = currentRelativePath.isEmpty() ? name : currentRelativePath + "/" + name;
            if (SnapshotFilesystem.shouldSkipSnapshotPath(relativePath, excludedLogicalPaths)) {
                continue;
            }

            Path sourcePath = sourceRoot.resolve(name);
            Path destinationPath = destinationRoot.resolve(name);
            BasicFileAttributes sourceAttributes = readAttributes(sourcePath);
            if (sourceAttributes.isDirectory()) {
                copyDirectory(sourcePath, destinationPath, excludedLogicalPaths, relativePath,
                        fileKey(sourceAttributes), destinationRootPath);
                continue;
            }
            if (!sourceAttributes.isRegularFile()) {
                continue;
            }

            SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRootPath, destinationPath.getParent());
            createDirectories(destinationPath.getParent());
            SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRootPath, destinationPath.getParent());
            byte[] content = SnapshotFilesystem.readStableSnapshotFile(sourcePath, fileKey(sourceAttributes));
            SnapshotFilesystem.writeStableSnapshotFile(destinationRootPath, destinationPath, content,
                    posixMode(sourcePath));
            BasicFileAttributes destinationAttributes = readAttributes(destinationPath);
            if (!destinationAttributes.isRegularFile()) {
                deleteRecursivelyQuietly(destinationPath);
            }
        }
    }

    private static void replaceDirectoryContents(Path sourceRoot, Path destinationRoot) {
        SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRoot, destinationRoot);
        createDirectories(destinationRoot);
        SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRoot, destinationRoot);
        SnapshotFilesystem.clearDirectory(destinationRoot);
        copyDirectory(sourceRoot, destinationRoot, Set.of());
    }

    // --- base dir -----------------------------------------------------------------

    /** Mirrors {@code defaultLocalSnapshotBaseDir}. */
    public static Path defaultLocalSnapshotBaseDir() {
        String configured = System.getenv(SNAPSHOT_DIR_ENV);
        if (configured != null && !configured.trim().isEmpty()) {
            return Paths.get(configured.trim());
        }
        String home = System.getProperty("user.home");
        String os = System.getProperty("os.name", "").toLowerCase();
        String tempDir = System.getProperty("java.io.tmpdir");
        Path base;
        if (os.contains("mac")) {
            base = home == null || home.isBlank()
                    ? Paths.get(tempDir)
                    : Paths.get(home, "Library", "Application Support");
        } else if (os.contains("win")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.trim().isEmpty()
                    && Paths.get(localAppData.trim()).isAbsolute()) {
                base = Paths.get(localAppData.trim());
            } else if (home != null && !home.isBlank()) {
                base = Paths.get(home, "AppData", "Local");
            } else {
                base = Paths.get(tempDir);
            }
        } else {
            String stateHome = System.getenv("XDG_STATE_HOME");
            if (stateHome != null && !stateHome.trim().isEmpty()
                    && Paths.get(stateHome.trim()).isAbsolute()) {
                base = Paths.get(stateHome.trim());
            } else if (home != null && !home.isBlank()) {
                base = Paths.get(home, ".local", "state");
            } else {
                base = Paths.get(tempDir);
            }
        }
        return base.resolve("openai-agents-js").resolve("sandbox-snapshots");
    }

    private static Path mkdtempForSnapshot(LocalSnapshotSpec spec) {
        Path baseDir = spec == null || spec.baseDir() == null
                ? defaultLocalSnapshotBaseDir()
                : Paths.get(spec.baseDir());
        try {
            Files.createDirectories(baseDir);
            return Files.createTempDirectory(baseDir, "openai-agents-sandbox-snapshot-");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    // --- helpers ------------------------------------------------------------------

    private static RemoteSnapshotStore remoteSnapshotStoreFromSpec(State state) {
        return state.snapshotSpec() instanceof RemoteSnapshotSpec remote ? remote.store() : null;
    }

    private static Map<String, Object> mapOrNull(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() instanceof String key) {
                result.put(key, entry.getValue());
            }
        }
        return result;
    }

    private static String stableManifestJson(Manifest manifest) {
        Map<String, Object> record = ManifestRecords.serialize(manifest).record();
        JsonNode node = STABLE_MAPPER.valueToTree(record);
        try {
            return STABLE_MAPPER.writeValueAsString(node);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void hashDirectory(MessageDigest digest, Path rootPath, Set<String> excludedLogicalPaths,
                                      String currentRelativePath, Object expectedSourceFileKey) {
        List<String> entries = new ArrayList<>(
                SnapshotFilesystem.readStableSnapshotDirectoryEntries(rootPath, expectedSourceFileKey));
        entries.sort(String::compareTo);
        for (String name : entries) {
            String relativePath = currentRelativePath.isEmpty() ? name : currentRelativePath + "/" + name;
            if (SnapshotFilesystem.shouldSkipSnapshotPath(relativePath, excludedLogicalPaths)) {
                continue;
            }

            Path entryPath = rootPath.resolve(name);
            BasicFileAttributes attributes = readAttributes(entryPath);
            if (attributes.isDirectory()) {
                appendHashFrame(digest, "dir", relativePath);
                hashDirectory(digest, entryPath, excludedLogicalPaths, relativePath, fileKey(attributes));
                continue;
            }
            if (!attributes.isRegularFile()) {
                continue;
            }

            byte[] content = SnapshotFilesystem.readStableSnapshotFile(entryPath, fileKey(attributes));
            appendHashFrame(digest, "file", relativePath);
            appendHashFrame(digest, "bytes", String.valueOf(content.length));
            digest.update(content);
        }
    }

    private static void appendHashFrame(MessageDigest digest, String label, String value) {
        // Length-delimited frames avoid collisions such as ["ab", "c"] vs ["a", "bc"].
        byte[] nul = {0};
        digest.update(label.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        digest.update(nul);
        digest.update(String.valueOf(value.length()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        digest.update(nul);
        digest.update(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        digest.update(nul);
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & 0xF, 16));
            builder.append(Character.forDigit(value & 0xF, 16));
        }
        return builder.toString();
    }

    private static BasicFileAttributes readAttributes(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Object fileKey(BasicFileAttributes attributes) {
        return attributes.fileKey();
    }

    private static Integer posixMode(Path path) {
        try {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
            int mode = 0;
            for (PosixFilePermission permission : permissions) {
                mode |= 1 << switch (permission) {
                    case OWNER_READ -> 8;
                    case OWNER_WRITE -> 7;
                    case OWNER_EXECUTE -> 6;
                    case GROUP_READ -> 5;
                    case GROUP_WRITE -> 4;
                    case GROUP_EXECUTE -> 3;
                    case OTHERS_READ -> 2;
                    case OTHERS_WRITE -> 1;
                    case OTHERS_EXECUTE -> 0;
                };
            }
            return mode & 0777;
        } catch (UnsupportedOperationException | IOException exception) {
            return null;
        }
    }

    private static void createDirectories(Path path) {
        try {
            Files.createDirectories(path);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void deleteRecursivelyQuietly(Path path) {
        try {
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                try (var stream = Files.newDirectoryStream(path)) {
                    for (Path entry : stream) {
                        deleteRecursivelyQuietly(entry);
                    }
                }
            }
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Best effort: mirrors `rm(..., { force: true })`.
        }
    }

    private static <T> T runUnchecked(Callable<T> operation) {
        try {
            return operation.call();
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new UncheckedIOException(new IOException(exception));
        }
    }
}


