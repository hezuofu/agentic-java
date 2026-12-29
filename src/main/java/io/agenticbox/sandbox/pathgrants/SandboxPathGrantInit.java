package io.agenticbox.sandbox.pathgrants;

import java.util.Objects;

/** Unvalidated path grant input. Mirrors {@code SandboxPathGrantInit}. */
public final class SandboxPathGrantInit {
    private final String path;
    private final String hostPath;
    private final boolean readOnly;
    private final String description;

    public SandboxPathGrantInit(String path, String hostPath, boolean readOnly, String description) {
        this.path = Objects.requireNonNull(path, "path");
        this.hostPath = hostPath;
        this.readOnly = readOnly;
        this.description = description;
    }

    public static Builder builder(String path) {
        return new Builder(path);
    }

    /** Re-opens a validated grant as input, e.g. to rebuild a manifest from an existing one. */
    public static SandboxPathGrantInit from(SandboxPathGrant grant) {
        return new SandboxPathGrantInit(grant.path(), grant.hostPath(), grant.readOnly(),
            grant.description());
    }

    public String path() {
        return path;
    }

    public String hostPath() {
        return hostPath;
    }

    public boolean readOnly() {
        return readOnly;
    }

    public String description() {
        return description;
    }

    public static final class Builder {
        private final String path;
        private String hostPath;
        private boolean readOnly;
        private String description;

        private Builder(String path) {
            this.path = path;
        }

        public Builder hostPath(String hostPath) {
            this.hostPath = hostPath;
            return this;
        }

        public Builder readOnly(boolean readOnly) {
            this.readOnly = readOnly;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public SandboxPathGrantInit build() {
            return new SandboxPathGrantInit(path, hostPath, readOnly, description);
        }
    }
}
