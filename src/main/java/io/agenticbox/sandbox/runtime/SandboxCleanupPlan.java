package io.agenticbox.sandbox.runtime;

import java.util.Set;

/**
 * What {@code cleanup()} intends to do, planned before anything is closed. Mirrors the
 * {@code SandboxCleanupPlan} shape in {@code runtime/manager.ts}: the decision is a value so it can
 * be inspected and tested without touching live sessions.
 *
 * @param closeTarget which owned sessions to close, and by extension which ones stay alive
 * @param forgetLivePreservedSessions drop remembered live-reuse handles after closing
 * @param removeFreshCreationSessionsFromSandboxState drop closed sessions from the persisted state
 * @param snapshotRetention whether snapshots referenced by preserved sessions must survive cleanup
 * @param deferredError a failure to raise after cleanup finishes, or null
 */
public record SandboxCleanupPlan(
    CloseTarget closeTarget,
    boolean forgetLivePreservedSessions,
    boolean removeFreshCreationSessionsFromSandboxState,
    SnapshotRetention snapshotRetention,
    RuntimeException deferredError
) {

    public SandboxCleanupPlan {
        closeTarget = closeTarget == null ? new CloseTarget.None() : closeTarget;
    }

    /** Which owned sessions cleanup closes. */
    public sealed interface CloseTarget {

        /** Close every owned session. */
        record All() implements CloseTarget {}

        /** Preserve every owned session. */
        record None() implements CloseTarget {}

        /** Close exactly these agent keys; the rest are preserved. */
        record Keys(Set<String> agentKeys) implements CloseTarget {
            public Keys {
                agentKeys = agentKeys == null ? Set.of() : Set.copyOf(agentKeys);
            }
        }
    }

    /** Snapshot lifetime decided by the plan. */
    public enum SnapshotRetention {
        /** Nothing references these snapshots any more, so they may be deleted. */
        DELETE,
        /** Referenced by preserved sessions; must survive cleanup. */
        RETAIN
    }
}
