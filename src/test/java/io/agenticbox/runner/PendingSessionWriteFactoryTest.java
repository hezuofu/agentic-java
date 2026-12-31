package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.Session;
import io.agenticbox.error.UserError;
import io.agenticbox.state.PendingSessionWrite;
import io.agenticbox.state.SessionWriteRecovery;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The producer half of the pending-write contract: what a resumed append checkpoints before it
 * writes, and what it records once the write is acknowledged.
 */
class PendingSessionWriteFactoryTest {

    private static Model.Item user(String text) {
        return Model.Item.user(text);
    }

    private static Model.Item assistant(String text) {
        return Model.Item.assistant(io.agenticbox.Agent.json(text));
    }

    /** Delegates to an in-memory session, optionally rewriting items during comparison. */
    private static final class ComparingSession implements Session.Editable {
        private final Session.Memory delegate;
        private final boolean mergeDuringComparison;

        ComparingSession(Session.Memory delegate, boolean mergeDuringComparison) {
            this.delegate = delegate;
            this.mergeDuringComparison = mergeDuringComparison;
        }

        @Override
        public String id() {
            return delegate.id();
        }

        @Override
        public Snapshot snapshot() {
            return delegate.snapshot();
        }

        @Override
        public boolean append(long expectedRevision, List<Model.Item> items) {
            return delegate.append(expectedRevision, items);
        }

        @Override
        public List<Model.Item> prepareHistoryItemsForPersistenceComparison(List<Model.Item> items) {
            if (!mergeDuringComparison || items.size() < 2) return items;
            // Collapsing two items into one breaks the "one comparable item per stored item" rule.
            List<Model.Item> merged = new ArrayList<>();
            merged.add(items.get(0));
            merged.addAll(items.subList(2, items.size()));
            return merged;
        }

        @Override
        public void addItems(List<Model.Item> items) {
            delegate.addItems(items);
        }

        @Override
        public Optional<Model.Item> popItem() {
            return delegate.popItem();
        }

        @Override
        public void clearSession() {
            delegate.clearSession();
        }

        @Override
        public boolean rewrite(long expectedRevision,
                               List<io.agenticbox.HistoryMutations.ReplaceFunctionCall> mutations) {
            return delegate.rewrite(expectedRevision, mutations);
        }

        @Override
        public void applyHistoryTransaction(String operationId,
                                           io.agenticbox.HistoryTransaction transaction) {
            delegate.applyHistoryTransaction(operationId, transaction);
        }
    }

    @Test
    void prepareRejectsStalePreparations() {
        assertThrows(UserError.class, () -> PendingSessionWriteFactory.prepare(
                " ", 0, 1, null, null, 1, 1, List.of()));
        assertThrows(UserError.class, () -> PendingSessionWriteFactory.prepare(
                "s", 1, 1, null, null, 1, 0, List.of()));
        assertThrows(UserError.class, () -> PendingSessionWriteFactory.prepare(
                "s", 0, 2, null, null, 3, 2, List.of()));
        assertThrows(UserError.class, () -> PendingSessionWriteFactory.prepare(
                "s", 0, 2, null, null, 2, 1, List.of()));
    }

    @Test
    void prepareNamesTheRangeItIsAboutToWrite() {
        var finalization = new PendingSessionWrite.TerminalToolFinalization(
                "stop_on_first_tool", "call-1", 1, "answer");

        var prepared = PendingSessionWriteFactory.prepare(
                "session-1", 1, 3, "omit", finalization, 3, 2, List.of(user("start")));

        assertEquals("session-1", prepared.sessionId());
        assertEquals(1, prepared.alreadyPersistedCount());
        assertEquals(3, prepared.persistedItemCount());
        assertEquals("omit", prepared.reasoningItemIdPolicy());
        assertEquals("answer", prepared.terminalToolFinalization().finalOutput());
        assertEquals(1, prepared.beforeItems().size());
    }

    @Test
    void promoteRecordsBothHalvesComparably() {
        var memory = new Session.Memory("session-1", List.of(user("start")));
        var prepared = PendingSessionWriteFactory.prepare("session-1", 1, 3, null, null, 3, 2,
                memory.snapshot().items());
        var appended = List.of(assistant("one"), assistant("two"));
        assertTrue(memory.append(memory.snapshot().revision(), appended));

        var ready = PendingSessionWriteFactory.promote(memory, prepared, List.of(user("start")),
                appended);

        assertEquals(1, ready.alreadyPersistedCount());
        assertEquals(3, ready.persistedItemCount());
        assertEquals(1, ready.beforeItems().size());
        assertEquals(appended, ready.comparableAppendItems());

        // The recovery side reads exactly this write: the append already happened, so it must
        // acknowledge without appending a second time.
        var recovered = SessionWriteRecovery.reconcile(memory, ready,
                List.of(user("start"), assistant("one"), assistant("two")));
        assertEquals(3, recovered.persistedItemCount());
        assertEquals(List.of(user("start"), assistant("one"), assistant("two")),
                recovered.snapshot().items());
    }

    @Test
    void aPreparedWriteIsCompletedByRecoveryWhenTheAppendNeverHappened() {
        var memory = new Session.Memory("session-1", List.of(user("start")));
        var prepared = PendingSessionWriteFactory.prepare("session-1", 1, 3, null, null, 3, 2,
                memory.snapshot().items());

        var recovered = SessionWriteRecovery.reconcile(memory, prepared,
                List.of(user("start"), assistant("one"), assistant("two")));

        assertEquals(3, recovered.persistedItemCount());
        assertEquals(3, memory.snapshot().items().size());
    }

    @Test
    void promoteRefusesAnotherSessionAndLostBoundaries() {
        var memory = new Session.Memory("session-1", List.of(user("start"), assistant("one")));
        var prepared = PendingSessionWriteFactory.prepare("session-1", 0, 2, null, null, 2, 2,
                List.of(user("start")));

        var other = new Session.Memory("session-2", List.of());
        var wrongSession = assertThrows(UserError.class,
                () -> PendingSessionWriteFactory.promote(other, prepared, List.of(), List.of()));
        assertTrue(wrongSession.getMessage().contains("different session"));

        var merging = new ComparingSession(memory, true);
        var lostBoundaries = assertThrows(UserError.class,
                () -> PendingSessionWriteFactory.promote(merging, prepared,
                        List.of(user("start"), assistant("one")), List.of(assistant("two"))));
        assertTrue(lostBoundaries.getMessage().contains("boundaries"));

        assertThrows(UserError.class,
                () -> PendingSessionWriteFactory.promote(memory, null, List.of(), List.of()));
    }

    @Test
    void captureWithoutAProducerStaysEmpty() {
        var memory = new Session.Memory("session-1", List.of(user("start")));
        var prepared = PendingSessionWriteFactory.prepare("session-1", 0, 1, null, null, 1, 1,
                memory.snapshot().items());

        assertNull(prepared.terminalToolFinalization());
        assertNull(prepared.handoffInput());
    }

    @Test
    void aResumedHandoffCheckpointsTheInputItWasAcceptedWith() {
        var memory = new Session.Memory("session-1", List.of(user("start")));
        var handoffInput = new PendingSessionWrite.HandoffInput(
                io.agenticbox.Agent.json(java.util.Map.of("x", 1)), null);

        var prepared = PendingSessionWriteFactory.prepare("session-1", 0, 1, null, null, 1, 1,
                memory.snapshot().items(), handoffInput);

        assertEquals("{\"x\":1}", prepared.handoffInput().originalInput().toString());
        assertEquals(List.of(), prepared.handoffInput().generatedItems(),
                "a snapshot without generated items stays empty rather than null");

        // The slot is only recorded on the prepared phase, so the append keeps nothing extra.
        assertTrue(memory.append(memory.snapshot().revision(), List.of(assistant("one"))));
        var ready = PendingSessionWriteFactory.promote(memory, prepared, List.of(user("start")),
                List.of(assistant("one")));
        assertEquals(1, ready.persistedItemCount());
    }
}
