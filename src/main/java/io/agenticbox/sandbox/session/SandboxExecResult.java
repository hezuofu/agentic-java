package io.agenticbox.sandbox.session;

/** Result of an exec command. Mirrors {@code SandboxExecResult} in session.ts. */
public record SandboxExecResult(
        String output,
        String stdout,
        String stderr,
        double wallTimeSeconds,
        Integer exitCode,
        Integer sessionId,
        Integer originalTokenCount) {

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String output;
        private String stdout;
        private String stderr;
        private double wallTimeSeconds;
        private Integer exitCode;
        private Integer sessionId;
        private Integer originalTokenCount;

        public Builder output(String value) {
            this.output = value;
            return this;
        }

        public Builder stdout(String value) {
            this.stdout = value;
            return this;
        }

        public Builder stderr(String value) {
            this.stderr = value;
            return this;
        }

        public Builder wallTimeSeconds(double value) {
            this.wallTimeSeconds = value;
            return this;
        }

        public Builder exitCode(Integer value) {
            this.exitCode = value;
            return this;
        }

        public Builder sessionId(Integer value) {
            this.sessionId = value;
            return this;
        }

        public Builder originalTokenCount(Integer value) {
            this.originalTokenCount = value;
            return this;
        }

        public SandboxExecResult build() {
            return new SandboxExecResult(output, stdout, stderr, wallTimeSeconds, exitCode, sessionId, originalTokenCount);
        }
    }
}
