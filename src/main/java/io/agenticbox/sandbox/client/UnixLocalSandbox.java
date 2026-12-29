package io.agenticbox.sandbox.client;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.capabilities.CapabilityChecker;
import io.agenticbox.sandbox.capabilities.SandboxCapabilities;
import io.agenticbox.sandbox.error.SandboxExecNonZeroError;
import io.agenticbox.sandbox.error.SandboxExecTimeoutError;
import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import io.agenticbox.sandbox.error.SandboxWorkspaceReadNotFoundError;
import io.agenticbox.sandbox.error.SandboxWorkspaceWriteTypeError;
import io.agenticbox.sandbox.archive.WorkspaceArchive;
import io.agenticbox.sandbox.fs.SnapshotFilesystem;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.process.RunProcess;
import io.agenticbox.sandbox.process.RunSandboxProcessOptions;
import io.agenticbox.sandbox.process.SandboxProcessResult;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.workspace.ResolvedSandboxPath;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import io.agenticbox.sandbox.workspace.WorkspacePathPolicy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A host-local sandbox session. Executes shell commands and performs workspace
 * file operations with path-traversal prevention, explicit grant enforcement,
 * process timeouts, bounded output, and separate streams. PTY interaction and
 * running as a different OS user are explicitly unsupported on the JVM and
 * throw {@link SandboxUnsupportedFeatureError}.
 */
public final class UnixLocalSandbox implements SandboxSession {
    private static final long DEFAULT_YIELD_MS = 10_000;

    private final String backendId;
    private final Path hostWorkspaceRoot;
    private final Manifest manifest;
    private final WorkspacePathPolicy pathPolicy;
    private final SandboxWorkspaceScope scope;
    private final SandboxCapabilities capabilities;
    private final boolean windows;
    private boolean closed;

    public UnixLocalSandbox(String backendId, Path hostWorkspaceRoot, Manifest manifest,
                            SandboxWorkspaceScope scope, SandboxCapabilities capabilities) {
        this.backendId = backendId;
        this.hostWorkspaceRoot = hostWorkspaceRoot.toAbsolutePath().normalize();
        this.manifest = manifest;
        this.pathPolicy = new WorkspacePathPolicy(manifest.root(), manifest.extraPathGrants());
        this.scope = scope;
        this.capabilities = capabilities;
        this.windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static Builder builder(Path hostWorkspaceRoot, Manifest manifest) {
        return new Builder(hostWorkspaceRoot, manifest);
    }

    @Override
    public String backendId() {
        return backendId;
    }

    @Override
    public boolean supportsPty() {
        return false;
    }

    @Override
    public SandboxExecResult execCommand(ExecCommandArgs args) {
        ensureOpen();
        if (args.ttyOrDefault()) {
            CapabilityChecker.requirePty();
        }
        if (args.runAs() != null) {
            CapabilityChecker.require(capabilities, io.agenticbox.sandbox.capabilities.CapabilityType.RUN_AS_USER);
        }
        long start = System.nanoTime();
        String shell = resolveShell(args);
        List<String> shellArgs;
        if (windows) {
            shellArgs = List.of("/d", "/s", "/c", args.cmd());
        } else {
            String flag = args.loginOrDefault() ? "-lc" : "-c";
            shellArgs = List.of(flag, args.cmd());
        }
        Path cwd = hostWorkspaceRoot;
        if (args.workdir() != null) {
            String anchored = scope == null ? args.workdir() : scope.anchor(args.workdir());
            cwd = toHostPath(anchored, true);
        }

        SandboxProcessResult result = RunProcess.run(
                shell,
                shellArgs,
                RunSandboxProcessOptions.builder()
                        .cwd(cwd)
                        .timeoutMs(args.yieldTimeMs() == null ? DEFAULT_YIELD_MS : args.yieldTimeMs())
                        .build());

        if (result.timedOut()) {
            throw new SandboxExecTimeoutError("Process timed out.", Map.of(
                    "cmd", args.cmd(),
                    "timeoutMs", args.yieldTimeMs() == null ? DEFAULT_YIELD_MS : args.yieldTimeMs()));
        }
        if (result.status() != null && result.status() != 0) {
            throw new SandboxExecNonZeroError("Command failed with exit code " + result.status() + ": " + result.stderr(),
                    Map.of("exitCode", result.status(), "cmd", args.cmd()));
        }
        double wallSeconds = (System.nanoTime() - start) / 1_000_000_000.0;
        String combined = combineOutput(result);
        return SandboxExecResult.builder()
                .output(combined)
                .stdout(result.stdout())
                .stderr(result.stderr())
                .wallTimeSeconds(wallSeconds)
                .exitCode(result.status())
                .build();
    }

    @Override
    public byte[] readFile(String path, long maxBytes) {
        ensureOpen();
        Path host = toHostPath(path, false);
        if (!Files.exists(host, LinkOption.NOFOLLOW_LINKS)) {
            throw new SandboxWorkspaceReadNotFoundError("File not found: " + path, Map.of("path", path));
        }
        byte[] content;
        try {
            content = Files.readAllBytes(host);
        } catch (IOException ex) {
            throw new SandboxWorkspaceReadNotFoundError("Failed to read file: " + path, Map.of("path", path));
        }
        if (maxBytes > 0 && content.length > maxBytes) {
            byte[] truncated = new byte[(int) maxBytes];
            System.arraycopy(content, 0, truncated, 0, truncated.length);
            return truncated;
        }
        return content;
    }

    @Override
    public void writeFile(String path, byte[] content) {
        ensureOpen();
        ResolvedSandboxPath resolved = pathPolicy.resolve(path, true);
        if (resolved.isWithinWorkspaceRoot()) {
            Path host = hostWorkspaceRoot.resolve(resolved.workspaceRelativePath()).normalize();
            SnapshotFilesystem.writeStableSnapshotFile(hostWorkspaceRoot, host, content, null);
        } else {
            SandboxPathGrant grant = resolved.grant();
            Path grantRoot = Path.of(grant.hasHostPath() ? grant.hostPath() : grant.path());
            Path host = grantRoot.resolve(hostPathRemainder(resolved, grant)).normalize();
            SnapshotFilesystem.writeStableSnapshotFile(grantRoot, host, content, null);
        }
    }

    @Override
    public List<SandboxDirectoryEntry> listDirectory(String path) {
        ensureOpen();
        Path host = toHostPath(path, false);
        if (!Files.isDirectory(host, LinkOption.NOFOLLOW_LINKS)) {
            throw new SandboxWorkspaceWriteTypeError("Not a directory: " + path, Map.of("path", path));
        }
        List<SandboxDirectoryEntry> entries = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(host)) {
            for (Path entry : stream) {
                String name = entry.getFileName().toString();
                String entryPath = (path == null || path.isEmpty() || "/".equals(path) ? "" : path)
                        + "/" + name;
                SandboxDirectoryEntry.Type type = Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)
                        ? SandboxDirectoryEntry.Type.DIR
                        : Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)
                        ? SandboxDirectoryEntry.Type.FILE
                        : SandboxDirectoryEntry.Type.OTHER;
                entries.add(SandboxDirectoryEntry.of(name, entryPath, type));
            }
        } catch (IOException ex) {
            throw new SandboxWorkspaceReadNotFoundError("Failed to list directory: " + path, Map.of("path", path));
        }
        entries.sort((left, right) -> left.name().compareTo(right.name()));
        return entries;
    }

    @Override
    public boolean exists(String path) {
        ensureOpen();
        Path host = toHostPath(path, false);
        return Files.exists(host, LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public byte[] createSnapshot() {
        ensureOpen();
        try {
            return WorkspaceArchive.create(hostWorkspaceRoot, manifest.ephemeralPersistencePaths());
        } catch (IOException ex) {
            throw new SandboxUnsupportedFeatureError("Failed to create workspace snapshot.", Map.of("cause", String.valueOf(ex.getMessage())));
        }
    }

    @Override
    public void restoreSnapshot(byte[] data) {
        ensureOpen();
        try {
            WorkspaceArchive.restore(data, hostWorkspaceRoot, null);
        } catch (IOException ex) {
            throw new SandboxUnsupportedFeatureError("Failed to restore workspace snapshot.", Map.of("cause", String.valueOf(ex.getMessage())));
        }
    }

    @Override
    public void close() {
        closed = true;
    }

    private String resolveShell(ExecCommandArgs args) {
        if (args.shell() != null && !args.shell().isBlank()) {
            return args.shell();
        }
        if (windows) {
            return "cmd.exe";
        }
        return "/bin/sh";
    }

    private String combineOutput(SandboxProcessResult result) {
        String stdout = result.stdout();
        String stderr = result.stderr();
        if (stdout.isEmpty()) {
            return stderr;
        }
        if (stderr.isEmpty()) {
            return stdout;
        }
        return stdout + "\n" + stderr;
    }

    /**
     * Resolves a sandbox path to a host path, enforcing the workspace root and
     * extra grants. Extra-grant host paths map to their hostPath base.
     */
    private Path toHostPath(String sandboxPath, boolean forWrite) {
        ResolvedSandboxPath resolved = pathPolicy.resolve(sandboxPath, forWrite);
        if (resolved.isWithinWorkspaceRoot()) {
            return hostWorkspaceRoot.resolve(resolved.workspaceRelativePath()).normalize();
        }
        SandboxPathGrant grant = resolved.grant();
        String hostBase = grant.hasHostPath() ? grant.hostPath() : grant.path();
        return Path.of(hostBase).resolve(hostPathRemainder(resolved, grant)).normalize();
    }

    private static String hostPathRemainder(ResolvedSandboxPath resolved, SandboxPathGrant grant) {
        String remainder = resolved.path().substring(grant.path().length());
        while (remainder.startsWith("/")) {
            remainder = remainder.substring(1);
        }
        return remainder;
    }

    private void ensureOpen() {
        if (closed) {
            throw new UserError("Sandbox session is closed.");
        }
    }

    public static final class Builder {
        private final Path hostWorkspaceRoot;
        private final Manifest manifest;
        private String backendId = "unix-local";
        private SandboxWorkspaceScope scope = SandboxWorkspaceScope.unanchored();
        private SandboxCapabilities capabilities = SandboxCapabilities.probe();

        private Builder(Path hostWorkspaceRoot, Manifest manifest) {
            this.hostWorkspaceRoot = hostWorkspaceRoot;
            this.manifest = manifest;
        }

        public Builder backendId(String backendId) {
            this.backendId = backendId;
            return this;
        }

        public Builder scope(SandboxWorkspaceScope scope) {
            this.scope = scope;
            return this;
        }

        public Builder capabilities(SandboxCapabilities capabilities) {
            this.capabilities = capabilities;
            return this;
        }

        public UnixLocalSandbox build() {
            return new UnixLocalSandbox(backendId, hostWorkspaceRoot, manifest, scope, capabilities);
        }
    }
}
