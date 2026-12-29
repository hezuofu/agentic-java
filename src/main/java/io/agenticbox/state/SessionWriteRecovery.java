package io.agenticbox.state;

import io.agenticbox.Model;
import io.agenticbox.RunException;
import io.agenticbox.Session;
import java.util.List;
import java.util.Objects;
import static io.agenticbox.RunException.Kind.CHECKPOINT;
import static io.agenticbox.RunException.Kind.SESSION_CONFLICT;

/** Reconciles an unacknowledged session append using its before/after content. */
public final class SessionWriteRecovery {
    private SessionWriteRecovery() {}

    public record Result(Session.Snapshot snapshot, int persistedItemCount) {}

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

    private static List<Model.Item> normalized(Session session, List<Model.Item> items) {
        return List.copyOf(session.prepareHistoryItemsForPersistenceComparison(items));
    }
}
