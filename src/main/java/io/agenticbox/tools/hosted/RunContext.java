package io.agenticbox.tools.hosted;

/**
 * Run context handed to hosted tool SPI methods and other callbacks, mirroring
 * the user-visible fields of {@code RunContext} (src/runContext.ts): the run
 * id, the active agent name, the current tool-call id when available, the
 * caller-supplied context object, the run usage so far, and the structured
 * input of the current agent-tool run when available.
 *
 * <p>The approval state machine lives in {@code io.agenticbox.run.RunApprovals}
 * and the runner's own {@code Agent.Context} mirror carries the same identity
 * values; this record is the self-contained contract hosted tool SPIs consume.</p>
 */
public record RunContext(String runId, String agent, String callId,
                         Object context, io.agenticbox.Model.Usage usage, Object toolInput,
                         RunApprovalAccess approvals) {
    public RunContext {
        runId = runId == null ? "" : runId;
        usage = usage == null ? io.agenticbox.Model.Usage.ZERO : usage;
    }

    public RunContext(String runId, String agent, String callId,
                      Object context, io.agenticbox.Model.Usage usage, Object toolInput) {
        this(runId, agent, callId, context, usage, toolInput, null);
    }

    public RunContext(String runId, String agent, String callId) {
        this(runId, agent, callId, null, io.agenticbox.Model.Usage.ZERO, null, null);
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

    /**
     * Whether the call is approved: {@code true} approved, {@code false} rejected, {@code null}
     * undecided. Returns {@code null} when this context is not attached to a run's approvals.
     */
    public Boolean isToolApproved(String toolName, String callId) {
        return approvals == null ? null : approvals.isToolApproved(toolName, callId);
    }

    /** Approves one tool call without making the decision sticky. */
    public void approveTool(io.agenticbox.items.RunToolApprovalItem item) {
        approveTool(item, false);
    }

    /** Approves one tool call, optionally making approval sticky for the tool. */
    public void approveTool(io.agenticbox.items.RunToolApprovalItem item, boolean alwaysApprove) {
        requireApprovals().approveTool(item, alwaysApprove);
    }

    /** Rejects one tool call without making the decision sticky. */
    public void rejectTool(io.agenticbox.items.RunToolApprovalItem item) {
        rejectTool(item, false, null);
    }

    /** Rejects one tool call, optionally making rejection sticky with a custom message. */
    public void rejectTool(io.agenticbox.items.RunToolApprovalItem item, boolean alwaysReject,
                           String message) {
        requireApprovals().rejectTool(item, alwaysReject, message);
    }

    private RunApprovalAccess requireApprovals() {
        if (approvals == null) {
            throw new IllegalStateException("This RunContext is not attached to a run's approvals");
        }
        return approvals;
    }

    /** Returns a copy carrying the supplied caller context object. */
    public RunContext withContext(Object value) {
        return new RunContext(runId, agent, callId, value, usage, toolInput, approvals);
    }

    /** Returns a copy carrying the supplied usage snapshot. */
    public RunContext withUsage(io.agenticbox.Model.Usage value) {
        return new RunContext(runId, agent, callId, context, value, toolInput, approvals);
    }

    @Override
    public String toString() {
        return "RunContext[runId=" + runId + ", agent=" + agent + ", callId=" + callId + "]";
    }
}
