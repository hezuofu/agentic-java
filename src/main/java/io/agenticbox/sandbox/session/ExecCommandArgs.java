package io.agenticbox.sandbox.session;

/** Arguments for {@code execCommand}. Mirrors {@code ExecCommandArgs} in session.ts. */
public record ExecCommandArgs(
        String cmd,
        String workdir,
        String shell,
        Boolean login,
        Boolean tty,
        Long yieldTimeMs,
        Integer maxOutputTokens,
        String runAs) {

    public static Builder builder(String cmd) {
        return new Builder(cmd);
    }

    public boolean ttyOrDefault() {
        return tty != null && tty;
    }

    public boolean loginOrDefault() {
        return login == null || login;
    }

    public static final class Builder {
        private final String cmd;
        private String workdir;
        private String shell;
        private Boolean login;
        private Boolean tty;
        private Long yieldTimeMs;
        private Integer maxOutputTokens;
        private String runAs;

        private Builder(String cmd) {
            this.cmd = cmd;
        }

        public Builder workdir(String workdir) {
            this.workdir = workdir;
            return this;
        }

        public Builder shell(String shell) {
            this.shell = shell;
            return this;
        }

        public Builder login(Boolean login) {
            this.login = login;
            return this;
        }

        public Builder tty(Boolean tty) {
            this.tty = tty;
            return this;
        }

        public Builder yieldTimeMs(Long yieldTimeMs) {
            this.yieldTimeMs = yieldTimeMs;
            return this;
        }

        public Builder maxOutputTokens(Integer maxOutputTokens) {
            this.maxOutputTokens = maxOutputTokens;
            return this;
        }

        public Builder runAs(String runAs) {
            this.runAs = runAs;
            return this;
        }

        public ExecCommandArgs build() {
            return new ExecCommandArgs(cmd, workdir, shell, login, tty, yieldTimeMs, maxOutputTokens, runAs);
        }
    }
}
