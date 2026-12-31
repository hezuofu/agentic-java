package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Which tool effects of a blocked turn may be replayed: a completed effect pair survives, an
 * unanswered or unfinished one does not, and reasoning only travels with the call it explains.
 */
class BlockedOutputSelectionTest {
    private static Model.Item item(String type) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", type);
        return new Model.Item(Model.Kind.OTHER, null, null, node);
    }

    private static Model.Item call(String callId) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call").put("name", "measure").put("callId", callId)
                .put("arguments", "{}");
        return new Model.Item(Model.Kind.TOOL_CALL, callId, "measure", node);
    }

    private static Model.Item result(String callId, String status) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call_result").put("callId", callId).put("name", "measure");
        if (status != null) node.put("status", status);
        node.put("output", JsonNodeFactory.instance.objectNode().put("type", "text")
                .put("text", "6"));
        return new Model.Item(Model.Kind.TOOL_RESULT, callId, "measure", node);
    }

    private static Model.Item hostedCall(String name, String status) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "hosted_tool_call").put("name", name).put("id", "hosted_1");
        if (status != null) node.put("status", status);
        return new Model.Item(Model.Kind.OTHER, null, null, node);
    }

    private static Model.Item reasoning(String id) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "reasoning_item").put("id", id);
        return new Model.Item(Model.Kind.OTHER, null, null, node);
    }

    private static Model.Item text(String value) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "message").put("role", "assistant");
        node.set("content", JsonNodeFactory.instance.arrayNode()
                .add(JsonNodeFactory.instance.objectNode().put("type", "output_text").put("text", value)));
        return new Model.Item(Model.Kind.ASSISTANT, null, null, node);
    }

    @Test
    void aCompletedEffectPairIsRetained() {
        var items = List.of(call("c1"), result("c1", "completed"));

        assertEquals(List.of(0, 1), BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0));
    }

    @Test
    void anUnansweredCallIsDropped() {
        var items = List.of(call("c1"));

        assertEquals(List.of(), BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0));
    }

    @Test
    void aCallWithTwoResultsIsDroppedAsAmbiguous() {
        var items = List.of(call("c1"), result("c1", "completed"), result("c1", "completed"));

        assertEquals(List.of(), BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0));
    }

    @Test
    void anUnfinishedResultIsDropped() {
        var items = List.of(call("c1"), result("c1", "in_progress"));

        assertEquals(List.of(), BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0));
    }

    @Test
    void aReplaySafeHostedCallIsRetainedWithoutAResult() {
        var items = List.of(hostedCall("web_search_call", "completed"), text("answer"));

        assertEquals(List.of(0), BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0));
    }

    @Test
    void aHostedCallWithoutCompletionEvidenceIsDropped() {
        var unfinished = List.of(hostedCall("web_search_call", "in_progress"));
        var missing = List.of(hostedCall("web_search_call", null));

        assertEquals(List.of(),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(unfinished, 0));
        assertEquals(List.of(),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(missing, 0));
    }

    @Test
    void reasoningTravelsOnlyWithTheCallItExplains() {
        var retained = List.of(reasoning("r1"), reasoning("r2"), call("c1"), result("c1", "completed"));
        var dropped = List.of(reasoning("r1"), text("rejected answer"), call("c1"),
                result("c1", "completed"));

        assertEquals(List.of(0, 1, 2, 3),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(retained, 0));
        assertEquals(List.of(2, 3),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(dropped, 0),
                "reasoning before a rejected message stays out of the replay");
    }

    @Test
    void nothingBeforeThePersistedMarkIsSelected() {
        var items = List.of(call("c1"), result("c1", "completed"), call("c2"),
                result("c2", "completed"));

        assertEquals(List.of(2, 3),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 2));
    }

    @Test
    void aResultWithoutCompletionEvidenceIsNeverClaimedAsHistory() {
        var missingStatus = List.of(call("c1"), result("c1", null));

        assertEquals(List.of(),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(missingStatus, 0),
                "a result the provider never marked complete is not replayable");
        assertEquals(List.of(),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(missingStatus, 1),
                "a durable call does not make an unfinished result replayable");
    }

    @Test
    void aProgramOwnerMustBeTheSinglePrecedingOwner() {
        var owner = JsonNodeFactory.instance.objectNode();
        owner.put("type", "program").put("callId", "prog_1");
        var member = JsonNodeFactory.instance.objectNode();
        member.put("type", "function_call").put("name", "measure").put("callId", "c1")
                .put("arguments", "{}");
        var caller = JsonNodeFactory.instance.objectNode().put("type", "program")
                .put("callerId", "prog_1");
        member.set("caller", caller);

        var resultNode = JsonNodeFactory.instance.objectNode();
        resultNode.put("type", "function_call_result").put("callId", "c1").put("name", "measure")
                .put("status", "completed");
        resultNode.set("output", JsonNodeFactory.instance.objectNode().put("type", "text")
                .put("text", "6"));
        resultNode.set("caller", JsonNodeFactory.instance.objectNode().put("type", "program")
                .put("callerId", "prog_1"));

        var items = List.of(new Model.Item(Model.Kind.OTHER, null, null, owner),
                new Model.Item(Model.Kind.TOOL_CALL, "c1", "measure", member),
                new Model.Item(Model.Kind.TOOL_RESULT, "c1", "measure", resultNode));

        assertEquals(List.of(0, 1, 2),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0),
                "the program that owns the call is retained with it");
    }

    @Test
    void executionEffectsAreDetectedPastThePersistedMark() {
        assertTrue(BlockedOutputSelection.hasBlockedOutputExecutionEffect(
                List.of(call("c1"), result("c1", "completed")), 0));
        assertFalse(BlockedOutputSelection.hasBlockedOutputExecutionEffect(
                List.of(call("c1"), result("c1", "completed")), 2), "both are already persisted");
        assertFalse(BlockedOutputSelection.hasBlockedOutputExecutionEffect(
                List.of(text("only text")), 0));
    }

    @Test
    void anUnrelatedObjectIsIgnored() {
        var node = (ObjectNode) JsonNodeFactory.instance.objectNode().put("type", "tool_approval_item");
        var items = List.of(new Model.Item(Model.Kind.OTHER, null, null, node),
                messageWithoutStatus());

        assertEquals(List.of(), BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0));
    }

    private static Model.Item messageWithoutStatus() {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "message").put("role", "user");
        return new Model.Item(Model.Kind.USER, null, null, node);
    }

    private static Model.Item toolSearchCall(String callId) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "tool_search_call").put("id", "ts_id").put("callId", callId)
                .put("status", "completed");
        return new Model.Item(Model.Kind.OTHER, null, null, node);
    }

    private static Model.Item toolSearchOutput(String callId, String loadedName) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "tool_search_output").put("callId", callId).put("status", "completed");
        node.putArray("tools").add(JsonNodeFactory.instance.objectNode()
                .put("type", "function").put("name", loadedName));
        return new Model.Item(Model.Kind.OTHER, null, null, node);
    }

    @Test
    void aDiscoveredCallIsRetainedWithTheSearchThatLoadedIt() {
        var items = List.of(toolSearchCall("ts_1"), toolSearchOutput("ts_1", "measure"),
                call("c1"), result("c1", "completed"));

        assertEquals(List.of(0, 1, 2, 3),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0),
                "the call, its result and the discovery that made it possible");
    }

    @Test
    void aDiscoveryThatLoadedAnotherToolDoesNotStripTheCall() {
        var items = List.of(toolSearchCall("ts_1"), toolSearchOutput("ts_1", "other"),
                call("c1"), result("c1", "completed"));

        assertEquals(List.of(2, 3),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(items, 0),
                "nothing shows the call needed a discovery, so it stands on its own");
    }

    @Test
    void aLoadedCallWhoseSearchOutputHasNoCallIsDropped() {
        var orphaned = List.of(toolSearchOutput("ts_1", "measure"),
                call("c1"), result("c1", "completed"));

        assertEquals(List.of(),
                BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(orphaned, 0),
                "the output claims to have loaded the tool but no completed call backs it");
    }
}
