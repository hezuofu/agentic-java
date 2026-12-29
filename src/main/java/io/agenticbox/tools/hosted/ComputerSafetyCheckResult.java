package io.agenticbox.tools.hosted;

import java.util.List;

/**
 * Result of an on-safety-check handler, mirroring {@code ComputerSafetyCheckResult}
 * in src/tool.ts:
 *
 * <ul>
 *   <li>{@code AcknowledgeAll} — the handler returned {@code true}: acknowledge all pending checks.</li>
 *   <li>{@code Reject} — the handler returned {@code false}: reject the call without executing it.</li>
 *   <li>{@code Acknowledge} — the handler returned an object acknowledging a specific subset of checks.</li>
 *   <li>{@code Unacknowledged} — the handler returned {@code void}: leave checks unacknowledged and allow execution.</li>
 * </ul>
 */
public sealed interface ComputerSafetyCheckResult {
    record AcknowledgeAll() implements ComputerSafetyCheckResult {}

    record Reject() implements ComputerSafetyCheckResult {}

    record Acknowledge(List<ComputerSafetyCheck> acknowledgedChecks) implements ComputerSafetyCheckResult {
        public Acknowledge {
            acknowledgedChecks = acknowledgedChecks == null ? List.of() : List.copyOf(acknowledgedChecks);
        }
    }

    record Unacknowledged() implements ComputerSafetyCheckResult {}
}
