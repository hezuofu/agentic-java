package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Optional handler to auto-approve or reject when approval is required,
 * mirroring {@code ShellOnApprovalFunction} in src/tool.ts. The {@code approvalItem}
 * is the raw run tool approval item supplied by the runner.
 */
@FunctionalInterface
public interface ShellOnApprovalFunction {
    ApprovalDecision handle(RunContext runContext, JsonNode approvalItem);
}
