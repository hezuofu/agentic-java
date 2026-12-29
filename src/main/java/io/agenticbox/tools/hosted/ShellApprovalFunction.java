package io.agenticbox.tools.hosted;

/**
 * Predicate determining whether a shell action requires approval, mirroring
 * {@code ShellApprovalFunction} in src/tool.ts.
 */
@FunctionalInterface
public interface ShellApprovalFunction {
    boolean requiresApproval(RunContext runContext, ShellAction action, String callId);
}
