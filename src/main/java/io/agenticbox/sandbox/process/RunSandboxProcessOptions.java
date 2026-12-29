package io.agenticbox.sandbox.process;

import java.nio.file.Path;
import java.util.Map;

/**
 * Options for {@link RunProcess}. Mirrors {@code RunSandboxProcessOptions}.
 */
public final class RunSandboxProcessOptions {
    private final Path cwd;
    private final Map<String, String> env;
    private final Long timeoutMs;
    private final Long maxOutputBytes;

    private RunSandboxProcessOptions(Path cwd, Map<String, String> env, Long timeoutMs, Long maxOutputBytes) {
        this.cwd = cwd;
        this.env = env == null ? null : Map.copyOf(env);
        this.timeoutMs = timeoutMs;
        this.maxOutputBytes = maxOutputBytes;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Path cwd() {
        return cwd;
    }

    public Map<String, String> env() {
        return env;
    }

    public Long timeoutMs() {
        return timeoutMs;
    }

    public Long maxOutputBytes() {
        return maxOutputBytes;
    }

    public static final class Builder {
        private Path cwd;
        private Map<String, String> env;
        private Long timeoutMs;
        private Long maxOutputBytes;

        public Builder cwd(Path cwd) {
            this.cwd = cwd;
            return this;
        }

        public Builder env(Map<String, String> env) {
            this.env = env;
            return this;
        }

        public Builder timeoutMs(Long timeoutMs) {
            this.timeoutMs = timeoutMs;
            return this;
        }

        public Builder maxOutputBytes(Long maxOutputBytes) {
            this.maxOutputBytes = maxOutputBytes;
            return this;
        }

        public RunSandboxProcessOptions build() {
            return new RunSandboxProcessOptions(cwd, env, timeoutMs, maxOutputBytes);
        }
    }
}
