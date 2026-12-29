package io.agenticbox.state;

import io.agenticbox.Model;
import io.agenticbox.RunException;
import io.agenticbox.Session;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionWriteRecoveryTest {
    private static final Model.Item BEFORE = Model.Item.user("before");
    private static final Model.Item ONE = Model.Item.user("one");
    private static final Model.Item TWO = Model.Item.user("two");
    private static final Model.Item THREE = Model.Item.user("three");

    private static PendingSessionWrite.AppendReady pending(String sessionId) {
        return new PendingSessionWrite.AppendReady(sessionId, 0, 2, "preserve",
                List.of(BEFORE), List.of(ONE, TWO), null);
    }

    @Test void reappliesAnAppendThatDidNotCommit() {
        var session = new Session.Memory("s", List.of(BEFORE));
        var result = SessionWriteRecovery.reconcile(session, pending("s"), List.of(ONE, TWO, THREE));
        assertEquals(2, result.persistedItemCount());
        assertEquals(List.of(BEFORE, ONE, TWO), session.getItems());
        assertEquals(1, session.snapshot().revision());
    }

    @Test void recognizesAnAppendThatCommittedButWasNotAcknowledged() {
        var session = new Session.Memory("s", List.of(BEFORE, ONE, TWO));
        long revision = session.snapshot().revision();
        var result = SessionWriteRecovery.reconcile(session, pending("s"), List.of(ONE, TWO, THREE));
        assertEquals(2, result.persistedItemCount());
        assertEquals(revision, result.snapshot().revision());
        assertEquals(List.of(BEFORE, ONE, TWO), session.getItems());
    }

    @Test void rejectsChangedHistoryAndWrongSessionWithoutMutation() {
        var changed = new Session.Memory("s", List.of(BEFORE, THREE));
        var failure = assertThrows(RunException.class, () -> SessionWriteRecovery.reconcile(
                changed, pending("s"), List.of(ONE, TWO, THREE)));
        assertEquals(RunException.Kind.SESSION_CONFLICT, failure.kind());
        assertEquals(List.of(BEFORE, THREE), changed.getItems());

        var wrong = new Session.Memory("other", List.of(BEFORE));
        var checkpoint = assertThrows(RunException.class, () -> SessionWriteRecovery.reconcile(
                wrong, pending("s"), List.of(ONE, TWO, THREE)));
        assertEquals(RunException.Kind.CHECKPOINT, checkpoint.kind());
    }
}
