package io.agenticbox.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The session-history transaction a turn runs under: it carries the deferred-item bookkeeping, it
 * rides along with a checkpoint, and an input prefix it contributes must be bound to the write's own
 * session.
 */
class SessionHistoryTransactionTest {
    private static PendingSessionWrite prepared() {
        return new PendingSessionWrite.Prepared("session-1", 0, 1, "preserve",
                List.of(Model.Item.user("hi")), null);
    }

    private static RunState state(PendingSessionWrite pending, PendingSessionHistoryTransaction tx) {
        return new RunState(RunStateSchema.CURRENT_SCHEMA_VERSION, RunStateSchema.JAVA_STATE_DIALECT,
                "cfg", "run-1", 10, 1, 0, RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, "session-1", 0,
                List.of(Model.Item.user("hi"), Model.Item.assistant(io.agenticbox.Agent.json("ok"))),
                pending, List.of("call-1"), Model.Usage.ZERO, List.of(), List.of(), List.of(),
                List.of(), null, null, List.of(new RunState.Frame("writer", List.of(), List.of(), 0)),
                null, null, null, null, null, null, Map.of(), null, null, tx,
                Agent.json(Map.of("call-1", "fingerprint")), Agent.json(List.of("call-2")),
                null, null, null, 0);
    }

    @Test
    void aTransactionTravelsWithItsCheckpoint() {
        var tx = new PendingSessionHistoryTransaction("op-1",
                PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, List.of(1), 0, 2, List.of(1));

        var restored = RunState.fromJson(state(prepared(), tx).toJson());

        assertEquals(tx, restored.historyTransaction());
        assertTrue(restored.historyTransaction().hasDeferredItems());
        assertEquals(List.of(1), restored.historyTransaction().deferredItemIndexes());
    }

    @Test
    void changingUnrelatedStatePreservesCheckpointRecoveryFields() {
        var tx = new PendingSessionHistoryTransaction("op-1",
                PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, List.of(1), 0, 2);
        var original = state(prepared(), tx);

        for (var copy : List.of(original.withSandbox(Map.of("backend", "test")),
                original.withTracing(Agent.json(Map.of()), null),
                original.withAcceptedResponse(true), original.withPersistedItemCount(1),
                original.withPendingSessionWrite(null))) {
            var restored = RunState.fromJson(copy.toJson());
            assertEquals(original.historyTransaction(), restored.historyTransaction());
            assertEquals(original.completedToolInvocations(), restored.completedToolInvocations());
            assertEquals(original.ambiguousToolInvocationCallIds(), restored.ambiguousToolInvocationCallIds());
            assertEquals(original.blockedSessionStartIndex(), restored.blockedSessionStartIndex());
        }
    }

    @Test
    void aStateWithoutATransactionWritesNoSuchSlot() {
        var json = state(prepared(), null).toJson();

        assertTrue(!json.contains("historyTransaction"), json);
        assertNull(RunState.fromJson(json).historyTransaction());
    }

    @Test
    void aTransactionNamesOnlyItemsTheRunHas() {
        var tx = new PendingSessionHistoryTransaction("op-1",
                PendingSessionHistoryTransaction.KIND_ACCEPTED_REPLACE, List.of(0), List.of(1), 0, 1,
                List.of(1));

        tx.assertIndexesWithin(2);
        assertThrows(IllegalArgumentException.class, () -> tx.assertIndexesWithin(1),
                "an index past the generated items is corrupt");
    }

    @Test
    void aTransactionPrefixIsPrependedToTheWritesOwnItems() {
        var prefix = List.of(Model.Item.user("carried"));

        var append = state(prepared(), null).pendingSessionWriteAppendItems(
                prepared(), prefix, "session-1");

        assertEquals(2, append.size());
        assertEquals("carried", append.get(0).data().asText(), "the prefix leads");
        assertEquals("hi", append.get(1).data().asText(), "the write owns items 0..1 of the run");
    }

    @Test
    void aPrefixWithoutASessionBindingIsRejected() {
        var state = state(prepared(), null);

        var failure = assertThrows(UserError.class, () -> state.pendingSessionWriteAppendItems(
                prepared(), List.of(Model.Item.user("carried")), null));

        assertTrue(failure.getMessage().contains("transaction-aware Session binding"),
                failure.getMessage());
    }

    @Test
    void aPrefixBoundToAnotherSessionIsRejected() {
        var state = state(prepared(), null);

        assertThrows(UserError.class, () -> state.pendingSessionWriteAppendItems(
                prepared(), List.of(Model.Item.user("carried")), "session-2"));
        assertThrows(UserError.class, () -> RunState.assertTransactionPrefixBinding(
                prepared(), List.of(), "session-2"));
        RunState.assertTransactionPrefixBinding(prepared(), List.of(), "session-1");
    }

    @Test
    void anUnknownTransactionKindIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PendingSessionHistoryTransaction(
                "op-1", "make_it_up", List.of(), 0, 1, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new PendingSessionHistoryTransaction(
                " ", PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, List.of(), 0, 1, List.of()));
    }
}
