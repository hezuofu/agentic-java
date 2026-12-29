package io.agenticbox.sandbox.docker;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Serializable Docker session state. Mirrors the container-identity subset of
 * {@code DockerSandboxSessionState} in {@code sandboxes/docker.ts}; the unix-local fields of the
 * TypeScript state are represented by the host workspace path here.
 */
public record DockerSandboxSessionState(
        String containerId,
        String image,
        Path workspaceRootPath,
        String defaultUser,
        String networkMode,
        Map<String, String> labels,
        List<Integer> exposedPorts) {

    public DockerSandboxSessionState {
        if (containerId == null || containerId.isBlank()) {
            throw new IllegalArgumentException("containerId is required");
        }
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        exposedPorts = exposedPorts == null ? List.of() : List.copyOf(exposedPorts);
    }
}
