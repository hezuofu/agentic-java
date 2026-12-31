package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.snapshot.SnapshotSpec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Backend options for the unix-local sandbox client. Mirrors
 * {@code UnixLocalSandboxClientOptions} in {@code sandboxes/unixLocal.ts}.
 *
 * <p>The TypeScript type extends {@code SandboxClientOptions}, an open record, so unknown keys are
 * simply carried along. This record keeps the known keys typed and keeps the untouched remainder in
 * {@link #extra()} so a caller reading raw options still sees them.</p>
 *
 * @param fileIOProtection host file protection policy, or null for the backend default
 * @param workspaceBaseDir directory the workspace is created under, or null for the system temp dir
 * @param snapshot snapshot to persist on serialize, or null
 * @param defaultShell shell used for commands, or null for the backend default
 * @param exposedPorts ports the client is allowed to expose
 * @param concurrencyLimits concurrency ceilings, or null
 * @param archiveLimits archive limits, or null; the record keeps a null distinct from default limits
 * @param extra options this backend does not read
 */
public record UnixLocalSandboxClientOptions(
        LocalFileIoProtection fileIOProtection,
        Path workspaceBaseDir,
        SnapshotSpec snapshot,
        String defaultShell,
        List<Integer> exposedPorts,
        SandboxConcurrencyLimits concurrencyLimits,
        SandboxArchiveLimits archiveLimits,
        Map<String, Object> extra
) {

    public UnixLocalSandboxClientOptions {
        exposedPorts = exposedPorts == null ? List.of() : List.copyOf(exposedPorts);
        extra = extra == null ? Map.of() : Map.copyOf(extra);
    }

    /** No options at all, matching {@code constructor(options = {})}. */
    public static UnixLocalSandboxClientOptions defaults() {
        return new UnixLocalSandboxClientOptions(null, null, null, null, List.of(), null, null,
                Map.of());
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Reads the known keys out of a raw option map, keeping the rest in {@link #extra()}.
     *
     * <p>Values whose shape does not match the expected type are ignored rather than cast, matching
     * how {@link SandboxClientOptions} treats the runtime's readers.</p>
     */
    public static UnixLocalSandboxClientOptions fromMap(Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            return defaults();
        }
        LocalFileIoProtection protection = null;
        Object protectionValue = values.get("fileIOProtection");
        if (protectionValue instanceof LocalFileIoProtection typed) {
            protection = typed;
        } else if (protectionValue instanceof String text) {
            protection = LocalFileIoProtection.fromWireValue(text);
        }
        Path baseDir = null;
        Object baseDirValue = values.get("workspaceBaseDir");
        if (baseDirValue instanceof Path path) {
            baseDir = path;
        } else if (baseDirValue instanceof String text && !text.isBlank()) {
            baseDir = Path.of(text);
        }
        SnapshotSpec snapshot = values.get("snapshot") instanceof SnapshotSpec typed ? typed : null;
        String defaultShell = values.get("defaultShell") instanceof String text ? text : null;
        List<Integer> exposedPorts = readPorts(values.get("exposedPorts"));
        SandboxConcurrencyLimits limits =
                values.get("concurrencyLimits") instanceof SandboxConcurrencyLimits typed
                        ? typed
                        : null;
        SandboxArchiveLimits archiveLimits =
                values.get("archiveLimits") instanceof SandboxArchiveLimits typed ? typed : null;
        return new UnixLocalSandboxClientOptions(protection, baseDir, snapshot, defaultShell,
                exposedPorts, limits, archiveLimits, unknownKeys(values));
    }

    /**
     * Applies the {@code create(...)} spread order: constructor options, then create args options,
     * then the snapshot/concurrency/archive inputs when the caller supplied them.
     */
    public UnixLocalSandboxClientOptions mergedWith(SandboxClientOptions createOptions,
                                                    SnapshotSpec createSnapshot,
                                                    SandboxConcurrencyLimits createLimits,
                                                    SandboxArchiveLimits createArchiveLimits) {
        UnixLocalSandboxClientOptions override =
                fromMap(createOptions == null ? Map.of() : createOptions.asMap());
        Map<String, Object> mergedExtra = new java.util.LinkedHashMap<>(extra);
        mergedExtra.putAll(override.extra());
        return new UnixLocalSandboxClientOptions(
                override.fileIOProtection != null ? override.fileIOProtection : fileIOProtection,
                override.workspaceBaseDir != null ? override.workspaceBaseDir : workspaceBaseDir,
                createSnapshot != null ? createSnapshot : override.snapshot != null
                        ? override.snapshot : snapshot,
                override.defaultShell != null ? override.defaultShell : defaultShell,
                override.exposedPorts.isEmpty() ? exposedPorts : override.exposedPorts,
                createLimits != null ? createLimits : override.concurrencyLimits,
                createArchiveLimits != null ? createArchiveLimits : override.archiveLimits,
                mergedExtra);
    }

    private static List<Integer> readPorts(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Integer> ports = new ArrayList<>(list.size());
        for (Object element : list) {
            if (element instanceof Number number) {
                ports.add(number.intValue());
            }
        }
        return ports;
    }

    private static Map<String, Object> unknownKeys(Map<String, Object> values) {
        Map<String, Object> rest = new java.util.LinkedHashMap<>(values);
        rest.remove("fileIOProtection");
        rest.remove("workspaceBaseDir");
        rest.remove("snapshot");
        rest.remove("defaultShell");
        rest.remove("exposedPorts");
        rest.remove("concurrencyLimits");
        rest.remove("archiveLimits");
        return rest;
    }

    /** Mutable builder for the record. */
    public static final class Builder {
        private LocalFileIoProtection fileIOProtection;
        private Path workspaceBaseDir;
        private SnapshotSpec snapshot;
        private String defaultShell;
        private List<Integer> exposedPorts = List.of();
        private SandboxConcurrencyLimits concurrencyLimits;
        private SandboxArchiveLimits archiveLimits;
        private Map<String, Object> extra = Map.of();

        public Builder fileIOProtection(LocalFileIoProtection value) {
            this.fileIOProtection = value;
            return this;
        }

        public Builder workspaceBaseDir(Path value) {
            this.workspaceBaseDir = value;
            return this;
        }

        public Builder snapshot(SnapshotSpec value) {
            this.snapshot = value;
            return this;
        }

        public Builder defaultShell(String value) {
            this.defaultShell = value;
            return this;
        }

        public Builder exposedPorts(List<Integer> value) {
            this.exposedPorts = value;
            return this;
        }

        public Builder concurrencyLimits(SandboxConcurrencyLimits value) {
            this.concurrencyLimits = value;
            return this;
        }

        public Builder archiveLimits(SandboxArchiveLimits value) {
            this.archiveLimits = value;
            return this;
        }

        public Builder extra(Map<String, Object> value) {
            this.extra = value;
            return this;
        }

        public UnixLocalSandboxClientOptions build() {
            return new UnixLocalSandboxClientOptions(fileIOProtection, workspaceBaseDir, snapshot,
                    defaultShell, exposedPorts, concurrencyLimits, archiveLimits, extra);
        }
    }
}

