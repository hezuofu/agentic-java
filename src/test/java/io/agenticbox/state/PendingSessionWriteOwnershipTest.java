package io.agenticbox.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Mirrors the reference's pending-session-write ownership helpers
 * ({@code getPendingSessionWriteAppendItems} / {@code assertPendingSessionWriteOwnership} /
 * {@code assertPendingSessionCompactionTerminalAuthority}) on the persisted checkpoint fields.
 */
class PendingSessionWriteOwnershipTest {
    private static final Model.Item ONE = Model.Item.user("one");
    private static final Model.Item TWO = Model.Item.user("two");
    private static final Model.Item THREE = Model.Item.user("three");

    private static RunState state(String stepType, int persistedCount, List<Model.Item> items,
                                  PendingSessionWrite pending, String previousResponseId) {
        return new RunState(
                RunStateSchema.CURRENT_SCHEMA_VERSION,
                RunStateSchema.JAVA_STATE_DIALECT,
                "config-1",
                "run-1",
                3,
                1,
                persistedCount,
                stepType,
                "session-1",
                1L,
                items,
                pending,
                List.of(),
                Model.Usage.ZERO,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                Map.of(),
                List.of(new RunState.Frame("writer", List.of(), List.of(), 0)),
                previousResponseId,
                null);
    }

    private static PendingSessionWrite.AppendReady appendReady(int from, int to, List<Model.Item> items) {
        return new PendingSessionWrite.AppendReady("session-1", from, to, "preserve",
                List.of(), List.copyOf(items), null);
    }

    @Test
    void withPendingSessionWriteLeavesTheOriginalUntouched() {
        RunState base = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 0, List.of(ONE, TWO), null, null);
        assertFalse(base.hasPendingSessionWrite());

        RunState withWrite = base.withPendingSessionWrite(appendReady(0, 2, List.of(ONE, TWO)));
        assertTrue(withWrite.hasPendingSessionWrite());
        assertFalse(base.hasPendingSessionWrite());

        // The write is part of the durable payload, so it survives a checkpoint round trip.
        RunState restored = RunState.fromJson(withWrite.toJson());
        assertTrue(restored.pendingSessionWrite() instanceof PendingSessionWrite.AppendReady);
        assertEquals(withWrite.newItems(), restored.pendingSessionWriteAppendItems());
    }

    @Test
    void appendItemsExposeOnlyTheOwnedSlice() {
        var pending = new PendingSessionWrite.Prepared("session-1", 1, 3, "preserve", List.of(), null);
        RunState state = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1, List.of(ONE, TWO, THREE), pending, null);
        assertEquals(List.of(TWO, THREE), state.pendingSessionWriteAppendItems());
    }

    @Test
    void appendItemsRejectAWriteThatOwnsNothingPersistable() {
        var pending = new PendingSessionWrite.Prepared("session-1", 0, 2, "preserve", List.of(), null);
        RunState state = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 0, List.of(ONE), pending, null);
        assertThrows(UserError.class, state::pendingSessionWriteAppendItems);
        assertThrows(UserError.class,
                () -> state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 0, List.of(ONE), null, null)
                        .pendingSessionWriteAppendItems());
    }

    @Test
    void ownershipAcceptsAnInterruptionCheckpoint() {
        var pending = appendReady(0, 2, List.of(ONE, TWO));
        var state = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 0, List.of(ONE, TWO), pending, null);
        SessionWriteRecovery.assertOwnership(state);
        // run_again checkpoints own the write as well.
        SessionWriteRecovery.assertOwnership(
                state(RunState.STEP_TYPE_NEXT_STEP_RUN_AGAIN, 0, List.of(ONE, TWO), pending, null));
    }

    @Test
    void ownershipRejectsStatefulRequestsAndCountDisagreements() {
        var pending = appendReady(0, 2, List.of(ONE, TWO));
        assertThrows(UserError.class, () -> SessionWriteRecovery.assertOwnership(
                state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 0, List.of(ONE, TWO), pending, "resp-1")));
        assertThrows(UserError.class, () -> SessionWriteRecovery.assertOwnership(
                state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1, List.of(ONE, TWO), pending, null)));
        assertThrows(UserError.class, () -> SessionWriteRecovery.assertOwnership(
                state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 0, List.of(ONE, TWO, THREE), pending, null)));
    }

    @Test
    void finalOutputStepNeedsAnOwnedTerminalFinalization() {
        var plain = appendReady(0, 2, List.of(ONE, TWO));
        assertThrows(UserError.class, () -> SessionWriteRecovery.assertOwnership(
                state(RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT, 0, List.of(ONE, TWO), plain, null)));

        var finalization = new PendingSessionWrite.TerminalToolFinalization(
                "stop_on_first_tool", "call-1", 1, "done");
        var owned = new PendingSessionWrite.AppendReady("session-1", 0, 2, "preserve",
                List.of(), List.of(ONE, TWO), finalization);
        SessionWriteRecovery.assertOwnership(
                state(RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT, 0, List.of(ONE, TWO), owned, null));
    }

    @Test
    void compactionTerminalAuthorityRequiresACompactionWrite() {
        var prepared = new PendingSessionWrite.Prepared("session-1", 0, 2, "preserve", List.of(), null);
        assertThrows(UserError.class, () -> SessionWriteRecovery.assertCompactionTerminalAuthority(
                state(RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT, 0, List.of(ONE, TWO), prepared, null)));

        var finalization = new PendingSessionWrite.TerminalToolFinalization(
                "stop_at_tool_names", "call-1", 1, "done");
        var compaction = new PendingSessionWrite.CompactionPending("session-1", 0, 2, "preserve", finalization);
        SessionWriteRecovery.assertCompactionTerminalAuthority(
                state(RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT, 2, List.of(ONE, TWO), compaction, null));
        // A non-terminal step makes no compaction claim at all.
        SessionWriteRecovery.assertCompactionTerminalAuthority(
                state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 0, List.of(ONE, TWO), prepared, null));
    }
}
