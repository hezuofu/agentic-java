package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Optional handler to auto-approve or reject when approval is required,
 * mirroring {@code ApplyPatchOnApprovalFunction} in src/tool.ts.
 */
@FunctionalInterface
public interface ApplyPatchOnApprovalFunction {
    ApprovalDecision handle(RunContext runContext, JsonNode approvalItem);
}
