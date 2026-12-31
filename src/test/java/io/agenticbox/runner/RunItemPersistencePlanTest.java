package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * How a turn decides what to persist: the ordinary append, the blocked turn that keeps only its
 * effects, and the accepted turn that has to replace what a blocked turn left behind.
 */
class RunItemPersistencePlanTest {
    private static Model.Item call(String callId) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call").put("name", "measure").put("callId", callId)
                .put("arguments", "{}");
        return new Model.Item(Model.Kind.TOOL_CALL, callId, "measure", node);
    }

    private static Model.Item result(String callId) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call_result").put("callId", callId).put("name", "measure")
                .put("status", "completed");
        node.set("output", JsonNodeFactory.instance.objectNode().put("type", "text")
                .put("text", "6"));
        return new Model.Item(Model.Kind.TOOL_RESULT, callId, "measure", node);
    }

    private static Model.Item text(String value) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "message").put("role", "assistant");
        node.set("content", JsonNodeFactory.instance.arrayNode()
                .add(JsonNodeFactory.instance.objectNode().put("type", "output_text").put("text", value)));
        return new Model.Item(Model.Kind.ASSISTANT, null, null, node);
    }

    @Test
    void anOrdinaryTurnAppendsEverythingPastTheMark() {
        var items = List.of(text("first"), text("second"));

        var plan = RunItemPersistencePlan.build(items, 1, Set.of(), false, true, null);

        assertEquals(List.of(1), plan.runItemsToPersist());
        assertEquals(List.of(), plan.runItemsToReplace());
        assertEquals(1, plan.processedRunItemCount());
        assertFalse(plan.useHistoryTransaction());
        assertNull(plan.transactionKind());
    }

    @Test
    void aBlockedTurnKeepsOnlyItsCompletedEffectsAndDefersTheRest() {
        var items = List.of(call("c1"), result("c1"), text("rejected answer"));

        var plan = RunItemPersistencePlan.build(items, 0, Set.of(), true, true, null);

        assertEquals(List.of(0, 1), plan.runItemsToPersist(), "the effect pair is kept");
        assertEquals(List.of(2), plan.deferredRunItemIndexes(), "the rejected answer waits");
        assertEquals(3, plan.processedRunItemCount());
        assertTrue(plan.transactional());
        assertEquals(RunItemPersistencePlan.TRANSACTION_BLOCKED_APPEND, plan.transactionKind());
    }

    @Test
    void aBlockedTurnWithoutEffectsPersistsNothing() {
        var items = List.of(text("rejected answer"));

        var plan = RunItemPersistencePlan.build(items, 0, Set.of(), true, true, null);

        assertEquals(List.of(), plan.runItemsToPersist());
        assertEquals(List.of(), plan.deferredRunItemIndexes());
        assertEquals(0, plan.processedRunItemCount());
        assertFalse(plan.transactional(), "nothing to write means no transaction");
    }

    @Test
    void aBlockedTurnWithoutTransactionCapabilityWritesNothing() {
        var items = List.of(call("c1"), result("c1"));

        var plan = RunItemPersistencePlan.build(items, 0, Set.of(), true, false, null);

        assertEquals(List.of(), plan.runItemsToPersist());
        assertFalse(plan.useHistoryTransaction());
    }

    @Test
    void aBlockedSnapshotResumesFromWhereItStopped() {
        var items = List.of(text("a"), text("b"), text("c"));
        var snapshot = new RunItemPersistencePlan.BlockedSnapshot(1, List.of(text("b"), text("c")), 2);

        var plan = RunItemPersistencePlan.build(items, 2, Set.of(), true, true, snapshot);

        assertEquals(2, plan.alreadyPersistedCount(), "a transaction-aware session trusts the live mark");
        assertEquals(List.of(2), plan.runItemsToPersist(), "only the item past the snapshot mark waits");
        assertEquals(RunItemPersistencePlan.TRANSACTION_BLOCKED_APPEND, plan.transactionKind());
    }

    @Test
    void aBlockedSnapshotWithoutTransactionCapabilityRewritesFromItsOwnMark() {
        var items = List.of(text("a"), text("b"));
        var snapshot = new RunItemPersistencePlan.BlockedSnapshot(1, List.of(text("b")), 1);

        var plan = RunItemPersistencePlan.build(items, 2, Set.of(), true, false, snapshot);

        assertEquals(1, plan.alreadyPersistedCount());
        assertEquals(List.of(1), plan.runItemsToPersist(),
                "without a transaction the snapshot items still have to be written");
        assertNull(plan.transactionKind());
    }

    @Test
    void anAcceptedTurnReplacesTheDeferredSuffix() {
        var items = List.of(text("call turn"), text("blocked"), text("accepted"));

        var plan = RunItemPersistencePlan.build(items, 3, Set.of(1), false, true, null);

        assertEquals(List.of(2), plan.runItemsToReplace(), "the item that took the deferred slot");
        assertEquals(List.of(1, 2), plan.runItemsToPersist(), "the suffix is rewritten from it");
        assertTrue(plan.transactional());
        assertEquals(RunItemPersistencePlan.TRANSACTION_ACCEPTED_REPLACE, plan.transactionKind());
    }

    @Test
    void anAcceptedTurnWithOnlyDeferredItemsReplacesFromTheAnchor() {
        var items = List.of(text("kept"), text("blocked"));

        var plan = RunItemPersistencePlan.build(items, 1, Set.of(1), false, true, null);

        assertEquals(List.of(0), plan.runItemsToReplace(), "the retained item anchors the suffix");
        assertEquals(List.of(0, 1), plan.runItemsToPersist());
        assertEquals(RunItemPersistencePlan.TRANSACTION_ACCEPTED_REPLACE, plan.transactionKind());
    }

    @Test
    void anAcceptedTurnWithoutAnAnchorIsRefused() {
        var items = List.of(text("blocked"));

        var failure = assertThrows(UserError.class,
                () -> RunItemPersistencePlan.build(items, 1, Set.of(0), false, true, null));

        assertTrue(failure.getMessage().contains("no retained anchor"), failure.getMessage());
    }

    @Test
    void anAcceptedTurnWithoutTransactionCapabilityIsRefused() {
        var items = List.of(text("blocked"), text("accepted"));

        var failure = assertThrows(UserError.class,
                () -> RunItemPersistencePlan.build(items, 1, Set.of(0), false, false, null));

        assertTrue(failure.getMessage().contains("Resume with the same transaction-aware session"),
                failure.getMessage());
    }

    @Test
    void aDeferredIndexPastTheRunIsDropped() {
        var items = List.of(text("only"));

        var plan = RunItemPersistencePlan.build(items, 1, Set.of(5), false, true, null);

        assertEquals(List.of(), plan.deferredRunItemIndexes());
        assertEquals(List.of(), plan.runItemsToPersist());
    }
}
