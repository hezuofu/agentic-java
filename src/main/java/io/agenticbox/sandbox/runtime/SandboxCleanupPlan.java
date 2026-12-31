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
 * @param snapshotRetention recorded snapshot-retention decision; it triggers no backend action.
 *     The reference cleanup never deletes snapshots either — its only snapshot removal is
 *     {@code replaceLocalSnapshot}, ported in {@code LocalSnapshots} — and the {@code SandboxSession}
 *     SPI on both sides has no snapshot deletion operation. The field records the decision for
 *     callers and tests only.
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

    /**
     * Snapshot lifetime decided by the plan. Recording only: cleanup does not delete snapshots
     * (neither does the reference cleanup), so no backend action is implied by either value.
     */
    public enum SnapshotRetention {
        /** Nothing references these snapshots any more; the decision records they need not be kept. */
        DELETE,
        /** Referenced by preserved sessions; the decision records they must survive cleanup. */
        RETAIN
    }
}
