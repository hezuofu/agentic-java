package io.agenticbox.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.RunException;
import io.agenticbox.Session;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Replacing a session's history: the swap only happens on a persistable compaction boundary, it is
 * undone when it fails, and a failure that cannot be undone names both failures.
 */
class SessionHistoryReplacementTest {
    /** A session whose history can be inspected and whose swap can be made to fail. */
    private static final class FragileSession implements Session.Editable {
        private final ArrayList<Model.Item> items = new ArrayList<>();
        /** How many upcoming adds should fail; lets the restore path succeed or fail on purpose. */
        int failNextAdds;
        private long revision;

        FragileSession(Model.Item... initial) {
            items.addAll(List.of(initial));
        }

        @Override public String id() { return "session-1"; }
        @Override public Snapshot snapshot() { return new Snapshot(revision, items); }
        @Override public boolean append(long expectedRevision, List<Model.Item> additions) {
            if (revision != expectedRevision) return false;
            addItems(additions);
            return true;
        }
        @Override public void addItems(List<Model.Item> additions) {
            if (failNextAdds > 0) {
                failNextAdds--;
                throw new IllegalStateException("session refuses the write");
            }
            items.addAll(List.copyOf(additions));
            revision++;
        }
        @Override public Optional<Model.Item> popItem() {
            return items.isEmpty() ? Optional.empty() : Optional.of(items.remove(items.size() - 1));
        }
        @Override public void clearSession() {
            items.clear();
            revision++;
        }
        @Override public boolean rewrite(long expectedRevision,
                List<io.agenticbox.HistoryMutations.ReplaceFunctionCall> mutations) {
            return revision == expectedRevision;
        }
        @Override public void applyHistoryTransaction(String operationId,
                io.agenticbox.HistoryTransaction transaction) {
            throw new UnsupportedOperationException();
        }
    }

    /** A session with no editable history at all. */
    private static final class ReadOnlySession implements Session {
        @Override public String id() { return "session-2"; }
        @Override public Snapshot snapshot() { return new Snapshot(0, List.of(Model.Item.user("old"))); }
        @Override public boolean append(long expectedRevision, List<Model.Item> items) { return false; }
    }

    @Test
    void aReplacementSwapsTheHistory() {
        var session = new FragileSession(Model.Item.user("old"));

        SessionWriteRecovery.replace(session, session.getItems(), List.of(Model.Item.user("new"),
                Model.Item.assistant(io.agenticbox.Agent.json("ok"))));

        assertEquals(2, session.getItems().size());
        assertEquals("new", session.getItems().get(0).data().asText());
        assertEquals("ok", session.getItems().get(1).data().asText());
    }

    @Test
    void aFailedReplacementPutsThePreviousItemsBack() {
        var previous = List.of(Model.Item.user("old"));
        var session = new FragileSession(Model.Item.user("old"));
        session.failNextAdds = 1;

        var failure = assertThrows(IllegalStateException.class,
                () -> SessionWriteRecovery.replace(session, previous, List.of(Model.Item.user("new"))));

        assertEquals("session refuses the write", failure.getMessage());
        assertEquals(previous, session.snapshot().items(),
                "the history is not left empty or half-written");
    }

    @Test
    void aReplacementThatCannotBeUndoneReportsBothFailures() {
        var session = new FragileSession(Model.Item.user("old"));
        session.failNextAdds = 2;

        var failure = assertThrows(RunException.class,
                () -> SessionWriteRecovery.replace(session, List.of(Model.Item.user("old")),
                        List.of(Model.Item.user("new"))));

        assertEquals(RunException.Kind.CHECKPOINT, failure.kind());
        assertEquals(2, failure.getSuppressed().length, "both the swap and the restore are reported");
        assertTrue(session.snapshot().items().isEmpty(),
                "the failed restore leaves the history cleared");
    }

    @Test
    void aSessionThatCannotBeEditedCannotBeReplaced() {
        var readOnly = new ReadOnlySession();

        var failure = assertThrows(RunException.class, () -> SessionWriteRecovery.replace(
                readOnly, readOnly.getItems(), List.of(Model.Item.user("new"))));

        assertEquals(RunException.Kind.CHECKPOINT, failure.kind());
        assertEquals(0, readOnly.snapshot().revision());
    }
}
