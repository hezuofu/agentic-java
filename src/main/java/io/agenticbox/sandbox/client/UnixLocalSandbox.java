package io.agenticbox.sandbox.client;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.capabilities.CapabilityChecker;
import io.agenticbox.sandbox.capabilities.SandboxCapabilities;
import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import io.agenticbox.sandbox.error.SandboxWorkspaceReadNotFoundError;
import io.agenticbox.sandbox.error.SandboxWorkspaceWriteTypeError;
import io.agenticbox.sandbox.archive.WorkspaceArchive;
import io.agenticbox.sandbox.fs.SnapshotFilesystem;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.local.LocalWorkspaceMaterializer;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.process.RunProcess;
import io.agenticbox.sandbox.process.RunSandboxProcessOptions;
import io.agenticbox.sandbox.process.SandboxProcessHandle;
import io.agenticbox.sandbox.shared.SandboxOutput;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxPtySession;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.WriteStdinArgs;
import io.agenticbox.sandbox.session.WorkspaceArchiveOptions;
import io.agenticbox.sandbox.workspace.ResolvedSandboxPath;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import io.agenticbox.sandbox.workspace.WorkspacePathPolicy;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A host-local sandbox session. Executes shell commands and performs workspace
 * file operations with path-traversal prevention, explicit grant enforcement,
 * process timeouts, bounded output, and separate streams.
 *
 * <p>Interactive sessions are opt-in through {@code builder(...).pipePty(true)}: the JVM has no
 * portable pty, so what this class offers is a long-lived shell on ordinary pipes that
 * {@code writeStdin} can type into. It reports itself as PTY-capable only when that option is on;
 * otherwise {@code tty} requests and {@code writeStdin} throw
 * {@link SandboxUnsupportedFeatureError} rather than pretending to be a terminal. Running as a
 * different OS user remains unsupported.</p>
 */
public final class UnixLocalSandbox implements SandboxSession, SandboxEntryMaterializer,
        SandboxPtySession {
    private static final long DEFAULT_YIELD_MS = 10_000;
    private static final long DEFAULT_WRITE_STDIN_YIELD_MS = 250L;
    private static final int OUTPUT_BUFFER_CHARS = 200_000;

    private final String backendId;
    private final Path hostWorkspaceRoot;
    private final Manifest manifest;
    private final WorkspacePathPolicy pathPolicy;
    private final SandboxWorkspaceScope scope;
    private final SandboxCapabilities capabilities;
    private final String defaultShell;
    private final boolean pipePtyEnabled;
    private final Map<Integer, PipeSession> pipeSessions = new ConcurrentHashMap<>();
    private final Map<Integer, SandboxProcessHandle> activeProcesses = new ConcurrentHashMap<>();
    private final AtomicInteger nextSessionId = new AtomicInteger();
    private final boolean windows;
    private boolean closed;
    /**
     * Archive caps used when restoring a workspace, mirroring the reference's mutable
     * {@code archiveLimits} field: the runtime sets them once the session is acquired and
     * {@link #restoreSnapshot(byte[], WorkspaceArchiveOptions)} falls back to them.
     */
    private io.agenticbox.sandbox.archive.SandboxArchiveLimits archiveLimits;

    public UnixLocalSandbox(String backendId, Path hostWorkspaceRoot, Manifest manifest,
                            SandboxWorkspaceScope scope, SandboxCapabilities capabilities) {
        this(backendId, hostWorkspaceRoot, manifest, scope, capabilities, null, false);
    }

    public UnixLocalSandbox(String backendId, Path hostWorkspaceRoot, Manifest manifest,
                            SandboxWorkspaceScope scope, SandboxCapabilities capabilities,
                            String defaultShell) {
        this(backendId, hostWorkspaceRoot, manifest, scope, capabilities, defaultShell, false);
    }

    public UnixLocalSandbox(String backendId, Path hostWorkspaceRoot, Manifest manifest,
                            SandboxWorkspaceScope scope, SandboxCapabilities capabilities,
                            String defaultShell, boolean pipePtyEnabled) {
        this.backendId = backendId;
        this.hostWorkspaceRoot = hostWorkspaceRoot.toAbsolutePath().normalize();
        this.manifest = manifest;
        this.pathPolicy = new WorkspacePathPolicy(manifest.root(), manifest.extraPathGrants());
        this.scope = scope;
        this.capabilities = capabilities;
        this.defaultShell = defaultShell;
        this.pipePtyEnabled = pipePtyEnabled;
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
        return pipePtyEnabled;
    }

    /** Host directory backing the workspace, used when the client persists session state. */
    public Path workspaceRoot() {
        return hostWorkspaceRoot;
    }

    /** The resolved manifest this session was created from. */
    public Manifest manifest() {
        return manifest;
    }

    @Override
    public SandboxExecResult execCommand(ExecCommandArgs args) {
        ensureOpen();
        if (args.ttyOrDefault()) {
            if (!pipePtyEnabled) {
                CapabilityChecker.requirePty();
            }
            return startPipeSession(args);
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

        long yieldMs = args.yieldTimeMs() == null ? DEFAULT_YIELD_MS : args.yieldTimeMs();
        SandboxProcessHandle handle = SandboxProcessHandle.start(shell, shellArgs,
                RunSandboxProcessOptions.builder().cwd(cwd).build());
        boolean exited = handle.awaitExit(yieldMs);
        double wallSeconds = (System.nanoTime() - start) / 1_000_000_000.0;
        SandboxOutput.TruncatedOutput truncated =
                SandboxOutput.truncateOutput(handle.combinedOutput(), args.maxOutputTokens());

        if (!exited) {
            // The reference does not kill a command that outlives its yield window: it hands back a
            // session id so the caller can poll or type with write_stdin.
            int sessionId = nextSessionId.getAndIncrement();
            activeProcesses.put(sessionId, handle);
            return SandboxExecResult.builder()
                    .output(truncated.text())
                    .stdout(handle.stdout())
                    .stderr(handle.stderr())
                    .wallTimeSeconds(wallSeconds)
                    .sessionId(sessionId)
                    .originalTokenCount(truncated.originalTokenCount())
                    .build();
        }

        // A non-zero exit is data, not an exception: the reference returns the code and lets the
        // shell tool render "Process exited with code N" for the model.
        return SandboxExecResult.builder()
                .output(truncated.text())
                .stdout(handle.stdout())
                .stderr(handle.stderr())
                .wallTimeSeconds(wallSeconds)
                .exitCode(handle.exitCode())
                .originalTokenCount(truncated.originalTokenCount())
                .build();
    }

    /**
     * Starts a long-lived shell whose stdin stays open so later {@link #writeStdin} calls can type
     * into it.
     *
     * <p>This is a <em>pipe-backed</em> session, not a terminal: stdio are ordinary pipes, merge
     * stderr into stdout, and the child never sees a tty, so line editing and full-screen
     * applications behave differently from the reference's node-pty sessions. The initial command is
     * fed as the first line of stdin instead of being passed to the shell, which is what keeps the
     * process alive for follow-up input.</p>
     */
    private SandboxExecResult startPipeSession(ExecCommandArgs args) {
        if (args.runAs() != null) {
            CapabilityChecker.require(capabilities,
                    io.agenticbox.sandbox.capabilities.CapabilityType.RUN_AS_USER);
        }
        long start = System.nanoTime();
        String shell = resolveShell(args);
        List<String> shellArgs = windows ? List.of() : List.of(args.loginOrDefault() ? "-l" : "-i");
        Path cwd = hostWorkspaceRoot;
        if (args.workdir() != null) {
            String anchored = scope == null ? args.workdir() : scope.anchor(args.workdir());
            cwd = toHostPath(anchored, true);
        }

        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(
                    new ArrayList<>(java.util.stream.Stream.concat(
                            java.util.stream.Stream.of(shell), shellArgs.stream()).toList()));
            builder.directory(cwd.toFile());
            builder.redirectErrorStream(true);
            process = builder.start();
        } catch (IOException ex) {
            throw new SandboxUnsupportedFeatureError("Failed to start a pipe-backed session.",
                    Map.of("shell", shell, "cause", String.valueOf(ex.getMessage())));
        }

        int sessionId = nextSessionId.getAndIncrement();
        PipeSession session = new PipeSession(sessionId, process);
        pipeSessions.put(sessionId, session);
        if (args.cmd() != null && !args.cmd().isBlank()) {
            session.write(args.cmd() + "\n");
        }
        long yieldMs = args.yieldTimeMs() == null ? DEFAULT_WRITE_STDIN_YIELD_MS : args.yieldTimeMs();
        session.awaitOutput(yieldMs);
        SandboxOutput.TruncatedOutput truncated =
                SandboxOutput.truncateOutput(session.drain(), args.maxOutputTokens());
        return SandboxExecResult.builder()
                .output(truncated.text())
                .stdout("")
                .stderr("")
                .wallTimeSeconds((System.nanoTime() - start) / 1_000_000_000.0)
                .sessionId(sessionId)
                .originalTokenCount(truncated.originalTokenCount())
                .build();
    }

    @Override
    public String writeStdin(WriteStdinArgs args) {
        ensureOpen();
        long startedAt = System.currentTimeMillis();
        int sessionId = (int) args.sessionId();
        SandboxProcessHandle running = activeProcesses.get(sessionId);
        if (running != null) {
            return writeToActiveProcess(running, sessionId, args);
        }
        PipeSession session = pipeSessions.get(sessionId);
        if (session == null) {
            // The reference reports a missing session as a formatted failure, not an exception.
            return SandboxOutput.formatExecResponse(SandboxOutput.ExecResponseArgs.exited(
                    "write_stdin failed: session not found: " + args.sessionId(), 0, 1));
        }
        if (args.hasChars()) {
            session.write(args.chars());
        }
        long yieldMs = args.yieldTimeMs() == null ? DEFAULT_WRITE_STDIN_YIELD_MS : args.yieldTimeMs();
        session.awaitOutput(yieldMs);
        SandboxOutput.TruncatedOutput truncated =
                SandboxOutput.truncateOutput(session.drain(), args.maxOutputTokens());
        double wallSeconds = (System.currentTimeMillis() - startedAt) / 1000.0;
        SandboxOutput.ExecResponseArgs response = session.exitCode() == null
                ? SandboxOutput.ExecResponseArgs.running(truncated.text(), wallSeconds,
                        (int) args.sessionId())
                : SandboxOutput.ExecResponseArgs.exited(truncated.text(), wallSeconds,
                        session.exitCode());
        return SandboxOutput.formatExecResponse(
                response.withOriginalTokenCount(truncated.originalTokenCount()));
    }

    /**
     * Types into, or polls, a non-tty session that outlived its yield window. An interrupt character
     * terminates the child, mirroring the reference's {@code SIGINT} on a non-tty session.
     */
    private String writeToActiveProcess(SandboxProcessHandle running, int sessionId,
                                        WriteStdinArgs args) {
        long startedAt = System.currentTimeMillis();
        if (args.hasChars()) {
            if (args.chars().indexOf('\u0003') >= 0) {
                running.interrupt();
            } else {
                try {
                    running.write(args.chars());
                } catch (IllegalStateException ignored) {
                    // The child closed stdin; polling still works.
                }
            }
        }
        long yieldMs = args.yieldTimeMs() == null ? DEFAULT_WRITE_STDIN_YIELD_MS : args.yieldTimeMs();
        running.awaitExit(yieldMs);
        SandboxOutput.TruncatedOutput truncated =
                SandboxOutput.truncateOutput(running.drainOutput(), args.maxOutputTokens());
        double wallSeconds = (System.currentTimeMillis() - startedAt) / 1000.0;
        Integer exitCode = running.exitCode();
        if (exitCode != null) {
            activeProcesses.remove(sessionId);
        }
        SandboxOutput.ExecResponseArgs response = exitCode == null
                ? SandboxOutput.ExecResponseArgs.running(truncated.text(), wallSeconds, sessionId)
                : SandboxOutput.ExecResponseArgs.exited(truncated.text(), wallSeconds, exitCode);
        return SandboxOutput.formatExecResponse(
                response.withOriginalTokenCount(truncated.originalTokenCount()));
    }

    /** Long-lived child process with a bounded, drained-on-read output buffer. */
    private static final class PipeSession {
        private final int id;
        private final Process process;
        private final Writer stdin;
        private final StringBuilder buffer = new StringBuilder();
        private final Thread pump;

        PipeSession(int id, Process process) {
            this.id = id;
            this.process = process;
            this.stdin = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
            this.pump = new Thread(this::readLoop, "pipe-pty-" + id);
            this.pump.setDaemon(true);
            this.pump.start();
        }

        private void readLoop() {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    append(line + "\n");
                }
            } catch (IOException ignored) {
                // The child closed its stdout; nothing left to collect.
            }
        }

        private synchronized void append(String chunk) {
            buffer.append(chunk);
            int overflow = buffer.length() - OUTPUT_BUFFER_CHARS;
            if (overflow > 0) {
                buffer.delete(0, overflow);
            }
        }

        synchronized String drain() {
            String out = buffer.toString();
            buffer.setLength(0);
            return out;
        }

        void write(String chars) {
            try {
                stdin.write(chars);
                stdin.flush();
            } catch (IOException ex) {
                throw new UserError("Pipe-backed session " + id + " is no longer writable: "
                        + ex.getMessage());
            }
        }

        void awaitOutput(long yieldMs) {
            long deadline = System.currentTimeMillis() + Math.max(0L, yieldMs);
            try {
                while (System.currentTimeMillis() < deadline && bufferLength() == 0) {
                    Thread.sleep(10L);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (yieldMs > 0) {
                try {
                    Thread.sleep(Math.min(yieldMs, 100L));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private synchronized int bufferLength() {
            return buffer.length();
        }

        Integer exitCode() {
            return process.isAlive() ? null : process.exitValue();
        }

        void destroy() {
            process.destroy();
        }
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
    public io.agenticbox.tools.hosted.Editor createEditor(String runAs) {
        ensureOpen();
        return new io.agenticbox.sandbox.session.SandboxEditor(pathPolicy,
                new io.agenticbox.tools.hosted.LocalEditor(hostWorkspaceRoot));
    }

    @Override
    public io.agenticbox.types.protocol.ToolOutputImage viewImage(
            io.agenticbox.sandbox.session.ViewImageArgs args) {
        ensureOpen();
        Path host = toHostPath(args.path(), false);
        if (!Files.exists(host, LinkOption.NOFOLLOW_LINKS)) {
            throw new io.agenticbox.error.UserError("Image file not found: " + args.path());
        }
        if (!Files.isRegularFile(host, LinkOption.NOFOLLOW_LINKS)) {
            throw new io.agenticbox.error.UserError("Image path is not a file: " + args.path());
        }
        long size;
        try {
            size = Files.size(host);
        } catch (IOException ex) {
            throw new io.agenticbox.error.UserError("Image file not found: " + args.path());
        }
        if (size > io.agenticbox.sandbox.shared.Media.MAX_VIEW_IMAGE_BYTES) {
            throw new io.agenticbox.error.UserError("Image file exceeds the 10 MB limit: " + args.path());
        }
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(host);
        } catch (IOException ex) {
            throw new io.agenticbox.error.UserError("Image file not found: " + args.path());
        }
        return io.agenticbox.sandbox.shared.Media.imageOutputFromBytes(args.path(), bytes);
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
        restoreSnapshot(data, WorkspaceArchiveOptions.NONE);
    }

    /**
     * Restores a workspace archive, enforcing the limits the caller passed or, when it passed
     * none, the ones the runtime applied through {@link #setArchiveLimits}. Mirrors the reference
     * falling back to {@code this.archiveLimits} in {@code hydrateWorkspace}.
     */
    @Override
    public void restoreSnapshot(byte[] data, WorkspaceArchiveOptions options) {
        ensureOpen();
        WorkspaceArchiveOptions effective = options == null ? WorkspaceArchiveOptions.NONE : options;
        io.agenticbox.sandbox.archive.SandboxArchiveLimits limits =
                effective.archiveLimits() != null ? effective.archiveLimits() : archiveLimits;
        try {
            WorkspaceArchive.restore(data, hostWorkspaceRoot,
                    io.agenticbox.sandbox.archive.ArchiveLimits.resolve(limits));
        } catch (IOException ex) {
            throw new SandboxUnsupportedFeatureError("Failed to restore workspace snapshot.", Map.of("cause", String.valueOf(ex.getMessage())));
        }
    }

    /** Stores the archive limits used by later restores, validating them like the reference does. */
    @Override
    public void setArchiveLimits(io.agenticbox.sandbox.archive.SandboxArchiveLimits limits) {
        io.agenticbox.sandbox.archive.ArchiveLimits.validate(limits);
        this.archiveLimits = limits;
    }

    @Override
    public void close() {
        closed = true;
        for (PipeSession session : pipeSessions.values()) {
            session.destroy();
        }
        pipeSessions.clear();
    }

    /**
     * Stages one manifest entry into the workspace, mirroring
     * {@code materializeEntry()} on the reference's unix-local session.
     *
     * <p>Destinations are resolved through the same path policy as file writes, so an entry can
     * only land inside the workspace root or an extra path grant. Local sources are resolved
     * against the workspace root and limited to the manifest's grants, matching the reference's
     * deferred skill discovery rules.</p>
     */
    @Override
    public void materializeEntry(String path, Entry entry) {
        ensureOpen();
        if (entry == null) {
            throw new UserError("materializeEntry requires an entry.");
        }
        String anchored = scope == null ? path : scope.anchor(path);
        Path destination = toHostPath(anchored, true);
        if (!destination.startsWith(hostWorkspaceRoot)) {
            throw new SandboxUnsupportedFeatureError(
                    "materializeEntry can only stage entries inside the workspace root.",
                    Map.of("path", String.valueOf(path)));
        }
        String logical = hostWorkspaceRoot.relativize(destination).toString().replace('\\', '/');
        LocalWorkspaceMaterializer.Options options = new LocalWorkspaceMaterializer.Options()
                .manifestRoot(manifest.root())
                .localSourceBaseDir(hostWorkspaceRoot)
                .localSourceGrants(manifest.extraPathGrants());
        LocalWorkspaceMaterializer.materializeEntry(hostWorkspaceRoot, logical, entry, options);
    }

    private String resolveShell(ExecCommandArgs args) {
        if (args.shell() != null && !args.shell().isBlank()) {
            return args.shell();
        }
        if (defaultShell != null && !defaultShell.isBlank()) {
            return defaultShell;
        }
        if (windows) {
            return "cmd.exe";
        }
        return "/bin/sh";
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
        private String defaultShell;
        private boolean pipePtyEnabled;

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

        /** Shell used when a command does not name one; null keeps the backend default. */
        public Builder defaultShell(String defaultShell) {
            this.defaultShell = defaultShell;
            return this;
        }

        /**
         * Enables pipe-backed interactive sessions. Off by default: without a real pty the session
         * reports {@code tty} requests as unsupported instead of silently degrading them.
         */
        public Builder pipePty(boolean enabled) {
            this.pipePtyEnabled = enabled;
            return this;
        }

        public UnixLocalSandbox build() {
            return new UnixLocalSandbox(backendId, hostWorkspaceRoot, manifest, scope, capabilities,
                    defaultShell, pipePtyEnabled);
        }
    }
}

