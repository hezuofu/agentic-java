package io.agenticbox.tools.hosted;

import java.util.List;
import java.util.Objects;

/**
 * Arguments passed to an on-safety-check handler, mirroring the
 * {@code ComputerOnSafetyCheckFunction} argument in src/tool.ts.
 */
public record ComputerSafetyCheckArgs(RunContext runContext,
                                      List<ComputerSafetyCheck> pendingSafetyChecks,
                                      ComputerAction action,
                                      String callId) {
    public ComputerSafetyCheckArgs {
        pendingSafetyChecks = pendingSafetyChecks == null ? List.of() : List.copyOf(pendingSafetyChecks);
        action = Objects.requireNonNull(action, "action");
    }
}
