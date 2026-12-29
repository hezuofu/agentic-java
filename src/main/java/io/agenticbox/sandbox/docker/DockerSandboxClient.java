package io.agenticbox.sandbox.docker;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Owns a Docker sandbox container and hands out sessions. Mirrors the lifecycle subset of
 * {@code DockerSandboxClient} in {@code sandboxes/docker.ts}: create the host workspace, start a
 * keep-alive container with the workspace bind-mounted at {@code /workspace}, and remove the
 * container on close.
 */
public final class DockerSandboxClient implements AutoCloseable {

    private static final Pattern SAFE_LABEL_KEY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");

    private final DockerSandboxClientOptions options;
    private Path workspaceRootPath;
    private String containerId;
    private DockerLaunchPlan launchPlan;

    public DockerSandboxClient() {
        this(DockerSandboxClientOptions.builder().build());
    }

    public DockerSandboxClient(DockerSandboxClientOptions options) {
        this.options = options == null ? DockerSandboxClientOptions.builder().build() : options;
    }

    /** Creates the host workspace and starts the container. Idempotent. */
    public synchronized DockerSandboxClient start() {
        return start(null, null);
    }

    /**
     * Creates the host workspace and starts the container with the mounts and labels derived from
     * {@code manifest} and {@code grants}. Idempotent: once a container is running the manifest is
     * ignored, because a live container keeps the mounts it was created with.
     */
    public synchronized DockerSandboxClient start(Manifest manifest, List<SandboxPathGrant> grants) {
        if (containerId != null) return this;
        try {
            Path base = options.workspaceBaseDir() == null
                    ? Path.of(System.getProperty("java.io.tmpdir"))
                    : options.workspaceBaseDir();
            Files.createDirectories(base);
            workspaceRootPath = Files.createTempDirectory(base, "agenticbox-docker-sandbox-");
        } catch (IOException failure) {
            throw new UserError("Failed to create the Docker sandbox workspace: " + failure.getMessage());
        }

        String name = "agenticbox-sandbox-" + UUID.randomUUID().toString().substring(0, 8);
        launchPlan = DockerLaunchPlan.plan(options, name,
                workspaceRootPath.toAbsolutePath().toString(), manifest, grants);
        var result = DockerCli.run(launchPlan.argv(), null, options.startTimeoutMs());
        if (!result.succeeded()) {
            throw new UserError("Failed to start Docker sandbox container: " + result.failureMessage());
        }
        containerId = new String(result.stdout(), java.nio.charset.StandardCharsets.UTF_8).strip();
        if (containerId.isEmpty()) {
            throw new UserError("Docker sandbox container did not report a container id");
        }
        return this;
    }

    /** The plan used for the current container, or empty when nothing was started from a manifest. */
    public synchronized java.util.Optional<DockerLaunchPlan> launchPlan() {
        return java.util.Optional.ofNullable(launchPlan);
    }

    /**
     * Resolves the host port docker assigned to {@code containerPort}. The run arguments publish
     * {@code 127.0.0.1::<port>}, so the host side is only known once the container is up.
     */
    public synchronized int hostPort(int containerPort) {
        if (containerId == null) {
            throw new UserError("Docker sandbox client has not been started.");
        }
        var result = DockerCli.run(
                List.of("port", containerId, containerPort + "/tcp"), null, options.startTimeoutMs());
        if (!result.succeeded()) {
            throw new io.agenticbox.sandbox.error.SandboxExposedPortUnavailableError(
                "docker did not report a host port for container port " + containerPort + ": "
                    + result.failureMessage(), null);
        }
        return DockerPorts.parseHostPort(
            new String(result.stdout(), java.nio.charset.StandardCharsets.UTF_8));
    }

    public synchronized DockerSandboxSession createSession() {
        start();
        return new DockerSandboxSession(state());
    }

    /**
     * Reattaches to a container created by an earlier process. The container must still exist; a
     * stopped container is started again. A missing container fails loudly rather than being silently
     * recreated, because a fresh container has none of the persisted filesystem state.
     */
    public synchronized DockerSandboxClient resume(String existingContainerId, Path existingWorkspaceRoot) {
        if (existingContainerId == null || existingContainerId.isBlank()) {
            throw new UserError("Docker sandbox resume requires a container id.");
        }
        var inspect = DockerCli.run(DockerCommands.inspect(existingContainerId), null, options.startTimeoutMs());
        if (!inspect.succeeded()) {
            throw new UserError(
                "Docker sandbox container " + existingContainerId + " no longer exists and cannot be resumed.");
        }
        boolean running = new String(inspect.stdout(), java.nio.charset.StandardCharsets.UTF_8)
                .strip().equalsIgnoreCase("true");
        if (!running) {
            var start = DockerCli.run(DockerCommands.start(existingContainerId), null, options.startTimeoutMs());
            if (!start.succeeded()) {
                throw new UserError(
                    "Failed to restart Docker sandbox container " + existingContainerId + ": "
                        + start.failureMessage());
            }
        }
        if (existingWorkspaceRoot != null && !Files.isDirectory(existingWorkspaceRoot)) {
            throw new UserError(
                "Docker sandbox workspace " + existingWorkspaceRoot + " no longer exists and cannot be resumed.");
        }
        this.containerId = existingContainerId;
        this.workspaceRootPath = existingWorkspaceRoot;
        return this;
    }

    public synchronized DockerSandboxSessionState state() {
        if (containerId == null) {
            throw new IllegalStateException("Docker sandbox client has not been started");
        }
        return new DockerSandboxSessionState(containerId, options.image(), workspaceRootPath,
                options.defaultUser(), options.networkMode(), options.labels(), options.exposedPorts());
    }

    public synchronized String containerId() {
        return containerId;
    }

    public synchronized Path workspaceRootPath() {
        return workspaceRootPath;
    }

    /** Removes the container. The host workspace is left in place for inspection. */
    @Override
    public synchronized void close() {
        if (containerId == null) return;
        String id = containerId;
        containerId = null;
        DockerCli.run(DockerCommands.remove(id), null, options.startTimeoutMs());
    }
}
