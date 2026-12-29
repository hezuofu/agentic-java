package io.agenticbox.tools.hosted;

/**
 * Predicate determining whether an apply-patch operation requires approval,
 * mirroring {@code ApplyPatchApprovalFunction} in src/tool.ts.
 */
@FunctionalInterface
public interface ApplyPatchApprovalFunction {
    boolean requiresApproval(RunContext runContext, ApplyPatchOperation operation, String callId);
}
