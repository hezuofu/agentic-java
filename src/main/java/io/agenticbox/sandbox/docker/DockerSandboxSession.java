package io.agenticbox.sandbox.docker;

import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import io.agenticbox.sandbox.session.SandboxSessionStateVersions;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A sandbox session backed by a running Docker container. Mirrors the exec/file subset of
 * {@code DockerSandboxSession} in {@code sandboxes/docker.ts}.
 *
 * <p>Divergences that are reported rather than faked: PTY interaction is unsupported (the
 * interface returns {@code false}), and snapshots are plain {@code tar} streams of
 * {@code /workspace} instead of the TypeScript version-1 archive format.</p>
 */
public final class DockerSandboxSession implements SandboxSession, SandboxSessionStateProvider {

    private static final long DEFAULT_TIMEOUT_MS = 120_000L;

    private final DockerSandboxSessionState state;
    private final long timeoutMs;

    public DockerSandboxSession(DockerSandboxSessionState state) {
        this(state, DEFAULT_TIMEOUT_MS);
    }

    public DockerSandboxSession(DockerSandboxSessionState state, long timeoutMs) {
        this.state = state;
        this.timeoutMs = timeoutMs;
    }

    public DockerSandboxSessionState state() {
        return state;
    }

    /**
     * Persisted view of this session. The container identity, image, host workspace and mount labels
     * all live in {@code providerState}; the manifest body is not owned by the Docker backend, so it
     * stays empty here and must be filled by whoever created the session.
     */
    @Override
    public SandboxSessionStateEnvelope stateEnvelope() {
        Map<String, Object> providerState = new LinkedHashMap<>();
        providerState.put("containerId", state.containerId());
        providerState.put("image", state.image());
        providerState.put("workspaceRootPath", state.workspaceRootPath() == null
            ? "" : state.workspaceRootPath().toString());
        providerState.put("defaultUser", state.defaultUser() == null ? "" : state.defaultUser());
        providerState.put("networkMode", state.networkMode() == null ? "" : state.networkMode());
        providerState.put("labels", state.labels());
        providerState.put("exposedPorts", state.exposedPorts());
        return new SandboxSessionStateEnvelope(
            SandboxSessionStateVersions.CURRENT,
            backendId(),
            false,
            Map.of(),
            null,
            null,
            null,
            true,
            Map.of(),
            providerState
        );
    }

    @Override
    public String backendId() {
        return "docker";
    }

    @Override
    public boolean supportsPty() {
        return false;
    }

    @Override
    public SandboxExecResult execCommand(ExecCommandArgs args) {
        String workdir = args.workdir() == null ? DockerCommands.MANIFEST_ROOT : args.workdir();
        String user = args.runAs() == null ? state.defaultUser() : args.runAs();
        var argv = DockerCommands.exec(state.containerId(), workdir, user, args.cmd(), false);
        var result = DockerCli.run(argv, null, timeoutMs);
        if (!result.succeeded() && result.error() != null) {
            throw new IllegalStateException(result.failureMessage());
        }
        return SandboxExecResult.builder()
                .output(text(result.stdout()) + result.stderr())
                .stdout(text(result.stdout()))
                .stderr(result.stderr())
                .exitCode(result.exitCode())
                .build();
    }

    @Override
    public byte[] readFile(String path, long maxBytes) {
        var result = DockerCli.run(execArgv("cat -- " + quote(path), false), null, timeoutMs);
        if (!result.succeeded()) {
            throw new IllegalStateException("docker read failed: " + result.failureMessage());
        }
        byte[] data = result.stdout();
        if (maxBytes > 0 && data.length > maxBytes) {
            return Arrays.copyOf(data, (int) maxBytes);
        }
        return data;
    }

    @Override
    public void writeFile(String path, byte[] content) {
        var result = DockerCli.run(execArgv("cat > " + quote(path), true),
                content == null ? new byte[0] : content, timeoutMs);
        if (!result.succeeded()) {
            throw new IllegalStateException("docker write failed: " + result.failureMessage());
        }
    }

    @Override
    public List<SandboxDirectoryEntry> listDirectory(String path) {
        var result = DockerCli.run(execArgv("ls -1p -- " + quote(path), false), null, timeoutMs);
        if (!result.succeeded()) {
            throw new IllegalStateException("docker list failed: " + result.failureMessage());
        }
        var entries = new ArrayList<SandboxDirectoryEntry>();
        for (String line : text(result.stdout()).split("\n")) {
            String name = line.strip();
            if (name.isEmpty()) continue;
            boolean directory = name.endsWith("/");
            String clean = directory ? name.substring(0, name.length() - 1) : name;
            entries.add(SandboxDirectoryEntry.of(clean, join(path, clean),
                    directory ? SandboxDirectoryEntry.Type.DIR : SandboxDirectoryEntry.Type.FILE));
        }
        return List.copyOf(entries);
    }

    @Override
    public boolean exists(String path) {
        var result = DockerCli.run(execArgv("test -e " + quote(path), false), null, timeoutMs);
        return result.succeeded();
    }

    @Override
    public byte[] createSnapshot() {
        var result = DockerCli.run(
                DockerCommands.exec(state.containerId(), DockerCommands.MANIFEST_ROOT, state.defaultUser(),
                        "tar -cf - -C " + DockerCommands.MANIFEST_ROOT + " .", false),
                null, timeoutMs);
        if (!result.succeeded()) {
            throw new IllegalStateException("docker snapshot failed: " + result.failureMessage());
        }
        return result.stdout();
    }

    @Override
    public void restoreSnapshot(byte[] data) {
        var result = DockerCli.run(
                DockerCommands.exec(state.containerId(), DockerCommands.MANIFEST_ROOT, state.defaultUser(),
                        "tar -xf - -C " + DockerCommands.MANIFEST_ROOT, true),
                data == null ? new byte[0] : data, timeoutMs);
        if (!result.succeeded()) {
            throw new IllegalStateException("docker snapshot restore failed: " + result.failureMessage());
        }
    }

    @Override
    public void close() {
        // The owning client removes the container; sessions do not stop it.
    }

    private List<String> execArgv(String command, boolean stdin) {
        return DockerCommands.exec(state.containerId(), DockerCommands.MANIFEST_ROOT,
                state.defaultUser(), command, stdin);
    }

    private static String join(String directory, String name) {
        if (directory.endsWith("/")) return directory + name;
        return directory + "/" + name;
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String text(byte[] bytes) {
        return new String(bytes == null ? new byte[0] : bytes, StandardCharsets.UTF_8);
    }
}
