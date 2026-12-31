package io.agenticbox.state;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.HistoryTransaction;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.runner.AgentInputItems.ReasoningItemIdPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pins how a pending session-history transaction is turned into the single operation a session
 * applies: which items it owns, what its prefix is, and when it is refused outright.
 */
class SessionHistoryTransactionsTest {
    private static Model.Item text(String value) {
        var data = JsonNodeFactory.instance.objectNode();
        data.put("type", "message");
        data.put("role", "assistant");
        data.set("content", JsonNodeFactory.instance.arrayNode()
                .add(JsonNodeFactory.instance.objectNode().put("type", "output_text").put("text", value)));
        return new Model.Item(Model.Kind.ASSISTANT, null, null, data);
    }

    private static Model.Item call(String callId) {
        var data = JsonNodeFactory.instance.objectNode();
        data.put("type", "function_call");
        data.put("name", "measure");
        data.put("callId", callId);
        data.set("arguments", JsonNodeFactory.instance.objectNode());
        return new Model.Item(Model.Kind.TOOL_CALL, callId, "measure", data);
    }

    private static Model.Item approvalRequest() {
        var data = JsonNodeFactory.instance.objectNode();
        data.put("type", "tool_approval_item");
        return new Model.Item(Model.Kind.OTHER, null, null, data);
    }

    @Test
    void anOperationIdNamesTheTurnKindAndRange() {
        assertEquals("run-7:3:blocked_append:2:5",
                SessionHistoryTransactions.operationId("run-7", 3,
                        PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, 2, 5));
    }

    @Test
    void aBlockedAppendCarriesTheInputPrefixAndTheItemsItOwns() {
        var generated = List.of(call("call_1"), approvalRequest(), text("answer"));
        var pending = new PendingSessionHistoryTransaction("op-1",
                PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, List.of(0, 2), 0, 3);
        var prefix = List.of(new Model.Item(Model.Kind.USER, null, null,
                JsonNodeFactory.instance.objectNode().put("type", "message").put("role", "user")
                        .set("content", JsonNodeFactory.instance.arrayNode()
                                .add(JsonNodeFactory.instance.objectNode()
                                        .put("type", "input_text").put("text", "hi")))));

        var transaction = (HistoryTransaction.AppendItems) SessionHistoryTransactions.build(
                pending, generated, prefix, ReasoningItemIdPolicy.PRESERVE);

        assertEquals(3, transaction.items().size(), "prefix, call and answer — never the approval row");
        assertEquals(Model.Kind.USER, transaction.items().get(0).kind());
        assertEquals(Model.Kind.TOOL_CALL, transaction.items().get(1).kind());
        assertEquals(Model.Kind.ASSISTANT, transaction.items().get(2).kind());
    }

    @Test
    void aBlockedAppendWithNothingToOwnIsRefused() {
        var pending = new PendingSessionHistoryTransaction("op-1",
                PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, List.of(), 0, 0);

        var failure = assertThrows(UserError.class, () -> SessionHistoryTransactions.build(
                pending, List.of(), List.of(), ReasoningItemIdPolicy.PRESERVE));

        assertEquals("Pending blocked session history transaction cannot be empty.",
                failure.getMessage());
    }

    @Test
    void anIndexOutsideTheRunIsRefused() {
        var pending = new PendingSessionHistoryTransaction("op-1",
                PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, List.of(4), 0, 1);

        var failure = assertThrows(UserError.class, () -> SessionHistoryTransactions.build(
                pending, List.of(text("answer")), List.of(), ReasoningItemIdPolicy.PRESERVE));

        assertTrue(failure.getMessage().contains("do not belong to the current RunState"),
                failure.getMessage());
    }

    @Test
    void anAcceptedReplacementCarriesTheSuffixAndItsReplacement() {
        var generated = List.of(text("draft"), text("accepted"));
        var pending = new PendingSessionHistoryTransaction("op-2",
                PendingSessionHistoryTransaction.KIND_ACCEPTED_REPLACE, List.of(1), List.of(0),
                1, 1, List.of());

        var transaction = (HistoryTransaction.ReplaceSuffix) SessionHistoryTransactions.build(
                pending, generated, List.of(), ReasoningItemIdPolicy.PRESERVE);

        assertEquals(1, transaction.expectedSuffix().size());
        assertEquals(1, transaction.replacement().size());
    }

    @Test
    void anAcceptedReplacementWithoutASuffixIsRefused() {
        var pending = new PendingSessionHistoryTransaction("op-2",
                PendingSessionHistoryTransaction.KIND_ACCEPTED_REPLACE, List.of(), List.of(),
                1, 1, List.of());

        var failure = assertThrows(UserError.class, () -> SessionHistoryTransactions.build(
                pending, List.of(text("only")), List.of(), ReasoningItemIdPolicy.PRESERVE));

        assertTrue(failure.getMessage().contains("requires a non-empty suffix and replacement"),
                failure.getMessage());
    }

    @Test
    void aMissingReasoningPolicyIsRefused() {
        var pending = new PendingSessionHistoryTransaction("op-1",
                PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND, List.of(0), 0, 1);

        var failure = assertThrows(UserError.class, () -> SessionHistoryTransactions.build(
                pending, List.of(text("answer")), List.of(), null));

        assertEquals("Session history transaction reasoning-item policy is missing.",
                failure.getMessage());
    }

    @Test
    void aCanonicalTransactionSurvivesTheRoundTripUnchanged() {
        var transaction = new HistoryTransaction.AppendItems(List.of(text("answer")));

        var canonical = SessionHistoryTransactions.canonicalize(transaction);

        assertEquals(SessionHistoryTransactions.toJson(transaction),
                SessionHistoryTransactions.toJson(canonical));
        assertEquals(transaction, canonical);
    }

    @Test
    void onlyUnpersistedEffectsCountAsBlockedOutput() {
        var completed = call("call_1");
        var result = JsonNodeFactory.instance.objectNode();
        result.put("type", "function_call_result").put("callId", "call_1")
                .put("name", "measure").put("status", "completed");
        result.set("output", JsonNodeFactory.instance.objectNode().put("type", "text")
                .put("text", "6"));
        var items = List.of(text("first"),
                new Model.Item(Model.Kind.TOOL_RESULT, "call_1", "measure", result));

        assertTrue(SessionHistoryTransactions.hasBlockedOutputExecutionEffect(items, 1),
                "the executed result still has to be replayed");
        assertTrue(!SessionHistoryTransactions.hasBlockedOutputExecutionEffect(items, 2),
                "both are already persisted");
        assertTrue(!SessionHistoryTransactions.hasBlockedOutputExecutionEffect(List.of(text("x")), 0),
                "text alone has no effect to replay");
        assertTrue(!SessionHistoryTransactions.hasBlockedOutputExecutionEffect(List.of(completed), 0),
                "an unanswered call is not an effect yet");
    }

    @Test
    void theBindingSurvivesWhileAnythingStillNeedsIt() {
        assertTrue(!SessionHistoryTransactions.keepsBinding(false, false, false, false));
        assertTrue(SessionHistoryTransactions.keepsBinding(true, false, false, false));
        assertTrue(SessionHistoryTransactions.keepsBinding(false, true, false, false));
        assertTrue(SessionHistoryTransactions.keepsBinding(false, false, true, false));
        assertTrue(SessionHistoryTransactions.keepsBinding(false, false, false, true));
    }

    @Test
    void aProvisionalBindingIsOnlyDroppedForItsOwnSession() {
        assertTrue(SessionHistoryTransactions.keepsProvisionalBinding("a", "b", false, false, false),
                "another session's binding is left alone");
        assertTrue(SessionHistoryTransactions.keepsProvisionalBinding("a", "a", true, false, false),
                "a pending transaction keeps it");
        assertTrue(!SessionHistoryTransactions.keepsProvisionalBinding("a", "a", false, false, false));
    }

    @Test
    void aSuffixThatNoLongerMatchesIsRefused() {
        SessionHistoryTransactions.assertBlockedSuffix(List.of(text("one"), text("two")),
                List.of(text("two")));

        var failure = assertThrows(UserError.class,
                () -> SessionHistoryTransactions.assertBlockedSuffix(List.of(text("one")),
                        List.of(text("two"))));

        assertEquals("Session history suffix no longer matches the transaction precondition.",
                failure.getMessage());
        assertThrows(UserError.class,
                () -> SessionHistoryTransactions.assertBlockedSuffix(List.of(text("one")), List.of()));
    }
}
