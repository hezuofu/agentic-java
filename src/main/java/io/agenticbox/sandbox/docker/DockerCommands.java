package io.agenticbox.sandbox.docker;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Pure argv builders for the docker CLI. Mirrors the command shapes in
 * {@code sandboxes/docker.ts} (container start, exec, copy, removal) so arguments can be asserted
 * without a running daemon.
 */
public final class DockerCommands {

    /** Default image used by the TypeScript client. */
    public static final String DEFAULT_IMAGE = "python:3.14-slim";

    /** Default workspace root inside the container. */
    public static final String MANIFEST_ROOT = "/workspace";

    /** Default keep-alive command run as PID 1. */
    public static final String DEFAULT_CONTAINER_COMMAND =
            "trap \"exit 0\" TERM INT; while true; do sleep 3600; done";

    private DockerCommands() {}

    public static List<String> runContainer(String image, String containerName, String workspaceHostPath,
                                            Map<String, String> labels, String networkMode,
                                            List<Integer> exposedPorts, String defaultUser,
                                            Map<String, String> environment) {
        List<String> args = new ArrayList<>(List.of("run", "-d", "--name", containerName));
        if (labels != null) {
            labels.forEach((key, value) -> {
                args.add("--label");
                args.add(key + "=" + value);
            });
        }
        args.add("-v");
        args.add(workspaceHostPath + ":" + MANIFEST_ROOT);
        args.add("-w");
        args.add(MANIFEST_ROOT);
        if (networkMode != null && !networkMode.isBlank()) {
            args.add("--network");
            args.add(networkMode);
        }
        if (exposedPorts != null) {
            for (Integer port : exposedPorts) {
                if (port == null) continue;
                args.add("-p");
                args.add("127.0.0.1::" + port);
            }
        }
        if (defaultUser != null && !defaultUser.isBlank()) {
            args.add("--user");
            args.add(defaultUser);
        }
        if (environment != null) {
            environment.forEach((key, value) -> {
                args.add("-e");
                args.add(key + "=" + value);
            });
        }
        args.add(image);
        args.add("/bin/sh");
        args.add("-c");
        args.add(DEFAULT_CONTAINER_COMMAND);
        return List.copyOf(args);
    }

    public static List<String> exec(String containerId, String workdir, String user, String command,
                                    boolean attachStdin) {
        List<String> args = new ArrayList<>();
        args.add("exec");
        if (attachStdin) args.add("-i");
        if (user != null && !user.isBlank()) {
            args.add("-u");
            args.add(user);
        }
        if (workdir != null && !workdir.isBlank()) {
            args.add("-w");
            args.add(workdir);
        }
        args.add(containerId);
        args.add("/bin/sh");
        args.add("-lc");
        args.add(command);
        return List.copyOf(args);
    }

    public static List<String> remove(String containerId) {
        return List.of("rm", "-f", containerId);
    }

    public static List<String> inspect(String containerId) {
        return List.of("inspect", "--format", "{{.State.Running}}", containerId);
    }

    public static List<String> start(String containerId) {
        return List.of("start", containerId);
    }

    public static List<String> listByLabel(String label) {
        return List.of("ps", "-a", "--filter", "label=" + label, "--format", "{{.Id}}");
    }

    public static List<String> containerLogs(String containerId) {
        return List.of("logs", containerId);
    }
}
