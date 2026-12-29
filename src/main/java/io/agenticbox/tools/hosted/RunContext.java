package io.agenticbox.tools.hosted;

/**
 * Minimal run-context identity handed to hosted tool SPI methods, mirroring the
 * portion of {@code RunContext} (src/runContext.ts) that the hosted tool
 * interfaces consume: the run id, the active agent name, and the current
 * tool-call id when available.
 *
 * <p>The JVM port does not yet model the full TypeScript {@code RunContext};
 * this identity record is the self-contained contract used by the hosted tool
 * SPIs so implementations can correlate calls across a run.
 */
public record RunContext(String runId, String agent, String callId) {
    public RunContext {
        runId = runId == null ? "" : runId;
    }

    public RunContext(String runId, String agent) {
        this(runId, agent, null);
    }

    /** A run context with no identity populated. */
    public static RunContext empty() {
        return new RunContext(null, null, null);
    }

    public boolean hasRunId() {
        return !runId.isEmpty();
    }

    @Override
    public String toString() {
        return "RunContext[runId=" + runId + ", agent=" + agent + ", callId=" + callId + "]";
    }
}
