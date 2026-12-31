package io.agenticbox.run;

/**
 * Per-invocation overrides for an agent used as a tool, mirroring the commonly used members of
 * {@code AgentToolRunOptions} in TypeScript. The runner applies these to the nested run only.
 *
 * @param context overrides the caller context seen by the nested run (null inherits the parent)
 * @param maxTurns overrides the turn budget of the nested run (null inherits)
 * @param errorHandlers overrides recoverable-failure handlers for the nested run (null inherits)
 */
public record AgentToolRunOptions(Object context, Integer maxTurns,
                                  io.agenticbox.runner.RunErrorHandlers errorHandlers) {
    public AgentToolRunOptions {
        if (maxTurns != null && maxTurns < 0) {
            throw new IllegalArgumentException("maxTurns must not be negative");
        }
    }

    public static AgentToolRunOptions empty() {
        return new AgentToolRunOptions(null, null, null);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Object context;
        private Integer maxTurns;
        private io.agenticbox.runner.RunErrorHandlers errorHandlers;

        public Builder context(Object value) { context = value; return this; }
        public Builder maxTurns(Integer value) { maxTurns = value; return this; }
        public Builder errorHandlers(io.agenticbox.runner.RunErrorHandlers value) {
            errorHandlers = value;
            return this;
        }

        public AgentToolRunOptions build() {
            return new AgentToolRunOptions(context, maxTurns, errorHandlers);
        }
    }
}
