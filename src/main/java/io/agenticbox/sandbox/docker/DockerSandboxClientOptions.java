package io.agenticbox.sandbox.docker;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Options for {@link DockerSandboxClient}. Mirrors {@code DockerSandboxClientOptions} in
 * {@code sandboxes/docker.ts} with the subset this port supports.
 */
public final class DockerSandboxClientOptions {
    private final String image;
    private final Path workspaceBaseDir;
    private final String networkMode;
    private final Map<String, String> labels;
    private final List<Integer> exposedPorts;
    private final String defaultUser;
    private final long startTimeoutMs;

    private DockerSandboxClientOptions(Builder builder) {
        this.image = builder.image == null || builder.image.isBlank()
                ? DockerCommands.DEFAULT_IMAGE : builder.image;
        this.workspaceBaseDir = builder.workspaceBaseDir;
        this.networkMode = builder.networkMode;
        this.labels = builder.labels == null ? Map.of() : Map.copyOf(builder.labels);
        this.exposedPorts = builder.exposedPorts == null ? List.of() : List.copyOf(builder.exposedPorts);
        this.defaultUser = builder.defaultUser;
        this.startTimeoutMs = builder.startTimeoutMs;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String image() {
        return image;
    }

    public Path workspaceBaseDir() {
        return workspaceBaseDir;
    }

    public String networkMode() {
        return networkMode;
    }

    public Map<String, String> labels() {
        return labels;
    }

    public List<Integer> exposedPorts() {
        return exposedPorts;
    }

    public String defaultUser() {
        return defaultUser;
    }

    public long startTimeoutMs() {
        return startTimeoutMs;
    }

    public static final class Builder {
        private String image;
        private Path workspaceBaseDir;
        private String networkMode;
        private Map<String, String> labels;
        private List<Integer> exposedPorts;
        private String defaultUser;
        private long startTimeoutMs = 120_000L;

        public Builder image(String image) {
            this.image = image;
            return this;
        }

        public Builder workspaceBaseDir(Path workspaceBaseDir) {
            this.workspaceBaseDir = workspaceBaseDir;
            return this;
        }

        public Builder networkMode(String networkMode) {
            this.networkMode = networkMode;
            return this;
        }

        public Builder labels(Map<String, String> labels) {
            this.labels = labels;
            return this;
        }

        public Builder exposedPorts(List<Integer> exposedPorts) {
            this.exposedPorts = exposedPorts;
            return this;
        }

        public Builder defaultUser(String defaultUser) {
            this.defaultUser = defaultUser;
            return this;
        }

        public Builder startTimeoutMs(long startTimeoutMs) {
            this.startTimeoutMs = startTimeoutMs;
            return this;
        }

        public DockerSandboxClientOptions build() {
            return new DockerSandboxClientOptions(this);
        }
    }
}
