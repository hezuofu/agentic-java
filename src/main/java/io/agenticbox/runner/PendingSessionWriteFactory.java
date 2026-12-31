package io.agenticbox.runner;

import io.agenticbox.Model;
import io.agenticbox.Session;
import io.agenticbox.error.UserError;
import io.agenticbox.state.PendingSessionWrite;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Creates the pending session write that surrounds an append, mirroring
 * {@code checkpointPreparedResumedSessionWrite} and {@code promotePreparedSessionWrite} in
 * {@code src/runner/sessionPersistence.ts}.
 *
 * <p>The pair exists so a crash between "history was appended" and "the run state was committed"
 * leaves evidence: the prepared write names the exact range that was about to be written, and the
 * promoted {@code append_ready} write names the comparable items that would prove the append
 * happened. {@link io.agenticbox.state.SessionWriteRecovery} is the reader of the same contract, so
 * producing it here closes the loop the port previously only consumed.</p>
 *
 * <p>Comparison always goes through the session's own
 * {@link Session#prepareHistoryItemsForPersistenceComparison(List)}, the same projection the
 * recovery side compares with, so a provider that normalizes items on the way in is compared
 * apple-to-apple on both halves.</p>
 */
public final class PendingSessionWriteFactory {

    private PendingSessionWriteFactory() {}

    /**
     * Builds the {@code prepared} write for an append of the range
     * {@code [alreadyPersistedCount, persistedItemCount)}.
     *
     * @param storedItems the session history the append is based on, captured before writing
     * @param terminalToolFinalization the producer capture, or {@code null} for a non-tool ending
     * @throws UserError when the preparation is stale: no session id, an empty range, a range that
     *     does not end at the last generated item, or an append whose size disagrees with the range
     */
    public static PendingSessionWrite.Prepared prepare(
            String sessionId,
            int alreadyPersistedCount,
            int persistedItemCount,
            String reasoningItemIdPolicy,
            PendingSessionWrite.TerminalToolFinalization terminalToolFinalization,
            int generatedItemCount,
            int appendItemCount,
            List<Model.Item> storedItems) {
        return prepare(sessionId, alreadyPersistedCount, persistedItemCount, reasoningItemIdPolicy,
                terminalToolFinalization, generatedItemCount, appendItemCount, storedItems, null);
    }

    /**
     * The same preparation, carrying the handoff input a resumed side effect was accepted with.
     *
     * @param handoffInput the accepted input view, or {@code null} when the turn runs no handoff
     */
    public static PendingSessionWrite.Prepared prepare(
            String sessionId,
            int alreadyPersistedCount,
            int persistedItemCount,
            String reasoningItemIdPolicy,
            PendingSessionWrite.TerminalToolFinalization terminalToolFinalization,
            int generatedItemCount,
            int appendItemCount,
            List<Model.Item> storedItems,
            PendingSessionWrite.HandoffInput handoffInput) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new UserError("Cannot prepare a Session append without a session ID.");
        }
        if (generatedItemCount != persistedItemCount
                || persistedItemCount <= alreadyPersistedCount
                || appendItemCount <= 0
                || appendItemCount != persistedItemCount - alreadyPersistedCount) {
            throw new UserError("Resumed Session write preparation is stale.");
        }
        return new PendingSessionWrite.Prepared(sessionId, alreadyPersistedCount, persistedItemCount,
                reasoningItemIdPolicy,
                storedItems == null ? List.of() : List.copyOf(storedItems),
                terminalToolFinalization, handoffInput);
    }

    /**
     * Promotes a prepared write to {@code append_ready} once the append succeeded, recording the
     * comparable form of both halves.
     *
     * @throws UserError when the session's comparison does not preserve item boundaries, or when the
     *     combined history drifted from what the append was based on — the same two failures the
     *     reference reports before it dares to acknowledge the write
     */
    public static PendingSessionWrite.AppendReady promote(
            Session session,
            PendingSessionWrite.Prepared prepared,
            List<Model.Item> storedItems,
            List<Model.Item> appendItems) {
        Objects.requireNonNull(session, "session");
        if (prepared == null) {
            throw new UserError("Prepared Session write state is missing.");
        }
        if (!session.id().equals(prepared.sessionId())) {
            throw new UserError(
                    "A prepared Session write belongs to a different session and cannot be resumed "
                            + "safely.");
        }
        List<Model.Item> stored = storedItems == null ? List.of() : storedItems;
        List<Model.Item> appended = appendItems == null ? List.of() : appendItems;
        List<Model.Item> beforeItems = comparable(session, stored);
        List<Model.Item> comparableAppendItems = comparable(session, appended);
        List<Model.Item> combined = comparable(session, concat(stored, appended));
        if (beforeItems.size() != stored.size()
                || comparableAppendItems.size() != appended.size()
                || combined.size() != stored.size() + appended.size()) {
            throw new UserError(
                    "Session persistence comparison must preserve stored item boundaries.");
        }
        List<Model.Item> expected = concat(beforeItems, comparableAppendItems);
        if (!combined.equals(expected)) {
            throw new UserError(
                    "Session history changed before a prepared resumed write could be completed "
                            + "safely.");
        }
        return new PendingSessionWrite.AppendReady(prepared.sessionId(),
                prepared.alreadyPersistedCount(), prepared.persistedItemCount(),
                prepared.reasoningItemIdPolicy(), beforeItems, comparableAppendItems,
                prepared.terminalToolFinalization());
    }

    /** The session's comparison projection of {@code items}. */
    private static List<Model.Item> comparable(Session session, List<Model.Item> items) {
        return List.copyOf(session.prepareHistoryItemsForPersistenceComparison(items));
    }

    private static List<Model.Item> concat(List<Model.Item> first, List<Model.Item> second) {
        if (first.isEmpty()) return List.copyOf(second);
        if (second.isEmpty()) return List.copyOf(first);
        List<Model.Item> result = new ArrayList<>(first.size() + second.size());
        result.addAll(first);
        result.addAll(second);
        return List.copyOf(result);
    }
}
