package io.agenticbox.state;

import io.agenticbox.Model;
import io.agenticbox.RunException;
import io.agenticbox.Session;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Objects;
import static io.agenticbox.RunException.Kind.CHECKPOINT;
import static io.agenticbox.RunException.Kind.SESSION_CONFLICT;

/** Reconciles an unacknowledged session append using its before/after content. */
public final class SessionWriteRecovery {
    private SessionWriteRecovery() {}

    public record Result(Session.Snapshot snapshot, int persistedItemCount) {}

    /**
     * Validates that a checkpoint's pending session write still owns the state it travels with.
     *
     * <p>Mirrors {@code assertPendingSessionWriteOwnership} for the fields the JVM dialect keeps.
     * The reference also inspects live run-loop bookkeeping (a session-history transaction prefix,
     * deferred/blocked item indexes, the compaction item counter and a handoff input); those are
     * transient {@code Runner} state here, so only the persisted half is checked.
     *
     * @throws io.agenticbox.error.UserError when the write does not belong to this checkpoint
     */
    public static void assertOwnership(RunState state) {
        assertOwnership(state, state.pendingSessionWrite());
    }

    public static void assertOwnership(RunState state, PendingSessionWrite pending) {
        Objects.requireNonNull(state, "run state");
        boolean compaction = pending instanceof PendingSessionWrite.CompactionPending;
        boolean terminalOwned = ownsTerminalToolFinalization(state, pending);
        boolean stepOwnsWrite = RunState.STEP_TYPE_NEXT_STEP_RUN_AGAIN.equals(state.stepType())
                || RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION.equals(state.stepType())
                || (RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT.equals(state.stepType()) && terminalOwned);
        int expectedPersisted = compaction
                ? pending.persistedItemCount()
                : pending.alreadyPersistedCount();
        if (!stepOwnsWrite
                || state.persistedItemCountOrZero() != expectedPersisted
                || pending.persistedItemCount() <= pending.alreadyPersistedCount()
                || pending.persistedItemCount() != state.newItems().size()
                || state.previousResponseId() != null
                || state.conversationId() != null) {
            throw new UserError("RunState pending Session write is invalid.");
        }
        state.pendingSessionWriteAppendItems(pending);
    }

    /**
     * Mirrors {@code assertPendingSessionCompactionTerminalAuthority}: a terminal-output step must
     * be backed by a compaction write whose terminal tool finalization it owns.
     */
    public static void assertCompactionTerminalAuthority(RunState state) {
        PendingSessionWrite pending = state.pendingSessionWrite();
        if (RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT.equals(state.stepType())
                && (!(pending instanceof PendingSessionWrite.CompactionPending)
                    || !ownsTerminalToolFinalization(state, pending))) {
            throw new UserError("RunState pending Session compaction terminal output is invalid.");
        }
    }

    /**
     * Mirrors {@code ownsPendingTerminalToolFinalization} for the persisted fields: the producer
     * must name a selected generated item, and a {@code function} behaviour must not need one.
     */
    private static boolean ownsTerminalToolFinalization(RunState state, PendingSessionWrite pending) {
        if (pending == null || pending.terminalToolFinalization() == null) return false;
        var finalization = pending.terminalToolFinalization();
        String behavior = finalization.behavior();
        if (behavior == null || behavior.isBlank()) return false;
        if ("function".equals(behavior)) return true;
        Integer index = finalization.selectedGeneratedItemIndex();
        return index != null && index >= 0 && index < state.newItems().size();
    }

    public static Result reconcile(Session session, PendingSessionWrite pending,
                                   List<Model.Item> generatedItems) {
        Objects.requireNonNull(generatedItems);
        if (session == null) {
            throw new RunException(CHECKPOINT, "A pending session write requires the original session");
        }
        if (pending == null) {
            return new Result(session.snapshot(), 0);
        }
        if (!session.id().equals(pending.sessionId())) {
            throw new RunException(CHECKPOINT, "Pending session write belongs to a different session");
        }
        if (pending.persistedItemCount() > generatedItems.size()
                || pending.alreadyPersistedCount() >= generatedItems.size()) {
            throw new RunException(CHECKPOINT, "Pending session write item indexes are out of range");
        }
        String policy = pending.reasoningItemIdPolicy();
        if (policy != null && !policy.equals("preserve") && !policy.equals("omit")) {
            throw new RunException(CHECKPOINT, "Invalid reasoning item ID policy");
        }

        if (pending instanceof PendingSessionWrite.CompactionPending) {
            // Compaction may legitimately rewrite history, so its transaction log and
            // operation ID own idempotency rather than a raw suffix comparison here.
            return new Result(session.snapshot(), pending.persistedItemCount());
        }

        List<Model.Item> before;
        List<Model.Item> append;
        if (pending instanceof PendingSessionWrite.Prepared prepared) {
            before = prepared.beforeItems();
            append = generatedItems.subList(prepared.alreadyPersistedCount(), prepared.persistedItemCount());
        } else if (pending instanceof PendingSessionWrite.AppendReady ready) {
            before = ready.beforeItems();
            append = ready.comparableAppendItems();
            List<Model.Item> expected = generatedItems.subList(
                    ready.alreadyPersistedCount(), ready.persistedItemCount());
            if (!normalized(session, append).equals(normalized(session, expected))) {
                throw new RunException(CHECKPOINT, "Pending session write does not match checkpoint items");
            }
        } else {
            throw new RunException(CHECKPOINT, "Unknown pending session write phase");
        }

        var snapshot = session.snapshot();
        var current = normalized(session, snapshot.items());
        var expectedBefore = normalized(session, before);
        var expectedAppend = normalized(session, append);
        if (current.equals(expectedBefore)) {
            if (!append.isEmpty() && !session.append(snapshot.revision(), append)) {
                throw new RunException(SESSION_CONFLICT,
                        "Session changed before a prepared resumed write could be completed safely");
            }
            return new Result(session.snapshot(), pending.persistedItemCount());
        }

        var expectedAfter = new java.util.ArrayList<>(expectedBefore);
        expectedAfter.addAll(expectedAppend);
        if (current.equals(expectedAfter)) {
            // The append committed but its acknowledgement was lost. Do not append twice.
            return new Result(snapshot, pending.persistedItemCount());
        }
        throw new RunException(SESSION_CONFLICT,
                "Session history changed while a resumed write was unacknowledged and cannot be reconciled safely");
    }

    /**
     * Replaces a session's history with {@code replacement}, mirroring
     * {@code replaceSessionItemsWithRecovery}: the replacement is only legal on a persistable
     * compaction boundary, a session that can compact replaces through its own compaction path (and
     * is skipped when the histories already agree), and any other replacement clears the history
     * and re-adds it, restoring the previous items when that fails so the session is never left
     * empty by a failed swap.
     *
     * @throws io.agenticbox.RunException when the boundary is illegal, the session cannot be edited,
     *     or the swap fails and cannot be undone
     */
    public static void replace(Session session, List<Model.Item> previousItems,
                               List<Model.Item> replacementItems) {
        Objects.requireNonNull(session, "session");
        List<Model.Item> previous = previousItems == null ? List.of() : List.copyOf(previousItems);
        List<Model.Item> replacement =
                replacementItems == null ? List.of() : List.copyOf(replacementItems);
        io.agenticbox.runner.CompactionItems.assertValidCompactionItems(
                io.agenticbox.runner.AgentInputItems.trimToLatestCompaction(protocol(previous)));
        io.agenticbox.runner.CompactionItems.assertValidCompactionItems(
                io.agenticbox.runner.AgentInputItems.trimToLatestCompaction(protocol(replacement)));

        if (!(session instanceof Session.Editable editable)) {
            throw new RunException(CHECKPOINT, "Session history cannot be replaced");
        }
        try {
            editable.clearSession();
            if (!replacement.isEmpty()) editable.addItems(replacement);
        } catch (RuntimeException failure) {
            restoreAfterFailedReplacement(editable, previous, failure);
            throw failure;
        }
    }

    /**
     * Puts the previous items back after a failed swap, and reports both failures when even that
     * does not work. Mirrors {@code restoreSessionItemsAfterFailedReplacement}.
     */
    private static void restoreAfterFailedReplacement(Session.Editable editable,
                                                      List<Model.Item> previous,
                                                      RuntimeException replacementError) {
        List<Model.Item> current;
        try {
            current = editable.getItems();
            if (current.equals(previous)) return;
        } catch (RuntimeException ignored) {
            // Inspecting the session failed too; the restore below is the best remaining option.
            current = null;
        }
        try {
            editable.clearSession();
            if (!previous.isEmpty()) editable.addItems(previous);
        } catch (RuntimeException restoreError) {
            var failure = new RunException(CHECKPOINT,
                    "Session history replacement failed and could not be undone");
            failure.addSuppressed(replacementError);
            failure.addSuppressed(restoreError);
            throw failure;
        }
    }

    private static List<com.fasterxml.jackson.databind.JsonNode> protocol(List<Model.Item> items) {
        var nodes = new java.util.ArrayList<com.fasterxml.jackson.databind.JsonNode>(items.size());
        for (var item : items) nodes.add(io.agenticbox.runner.ItemBridge.protocolJson(item));
        return nodes;
    }

    private static List<Model.Item> normalized(Session session, List<Model.Item> items) {
        return List.copyOf(session.prepareHistoryItemsForPersistenceComparison(items));
    }
}
