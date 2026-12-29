package io.agenticbox.sandbox.runtime;

import java.util.Map;
import java.util.Set;

/**
 * Outcome of executing a {@link SandboxCleanupPlan}. Close failures are collected per agent key
 * rather than aborting the loop, so one broken backend cannot keep the rest of the sandboxes alive.
 *
 * @param closedAgentKeys agent keys whose sessions were closed successfully
 * @param closeErrors failures keyed by agent key
 * @param snapshotRetention retention decision the plan carried
 */
public record SandboxCleanupResult(
    Set<String> closedAgentKeys,
    Map<String, RuntimeException> closeErrors,
    SandboxCleanupPlan.SnapshotRetention snapshotRetention
) {

    public SandboxCleanupResult {
        closedAgentKeys = closedAgentKeys == null ? Set.of() : Set.copyOf(closedAgentKeys);
        closeErrors = closeErrors == null ? Map.of() : Map.copyOf(closeErrors);
    }

    public boolean hasCloseErrors() {
        return !closeErrors.isEmpty();
    }
}
