package io.agenticbox.tools.hosted;

import io.agenticbox.items.RunToolApprovalItem;

/**
 * Approval surface backing {@link RunContext}'s approval helpers, mirroring the approval methods
 * of {@code RunContext} in TypeScript ({@code isToolApproved}, {@code approveTool},
 * {@code rejectTool}). Implemented by the runner with its approval store.
 */
public interface RunApprovalAccess {
    /** {@code true} approved, {@code false} rejected, {@code null} undecided. */
    Boolean isToolApproved(String toolName, String callId);

    void approveTool(RunToolApprovalItem item, boolean alwaysApprove);

    void rejectTool(RunToolApprovalItem item, boolean alwaysReject, String message);
}
