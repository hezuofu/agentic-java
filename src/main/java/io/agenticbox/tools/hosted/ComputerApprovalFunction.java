package io.agenticbox.tools.hosted;

/**
 * Predicate determining whether a computer action requires approval, mirroring
 * {@code ComputerApprovalFunction} in src/tool.ts.
 */
@FunctionalInterface
public interface ComputerApprovalFunction {
    boolean requiresApproval(RunContext runContext, ComputerAction action, String callId);
}
