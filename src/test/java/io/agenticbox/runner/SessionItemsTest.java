package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/** Session row reconciliation and tool result correlation parity. */
class SessionItemsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode object() {
        return MAPPER.createObjectNode();
    }

    private static JsonNode functionCall(String callId) {
        ObjectNode node = object();
        node.put("type", "function_call");
        node.put("callId", callId);
        node.put("name", "lookup");
        node.put("arguments", "{}");
        return node;
    }

    private static JsonNode functionCallResult(String callId) {
        ObjectNode node = object();
        node.put("type", "function_call_result");
        node.put("callId", callId);
        node.put("name", "lookup");
        node.put("output", "done");
        return node;
    }

    private static JsonNode shellCall(String callId) {
        ObjectNode node = object();
        node.put("type", "shell_call");
        node.put("callId", callId);
        return node;
    }

    private static JsonNode shellOutput(String callId) {
        ObjectNode node = object();
        node.put("type", "shell_call_output");
        node.put("callId", callId);
        return node;
    }

    @Test
    void correlationKeysPairCallsWithResults() {
        ToolResultCorrelation.Correlation call =
                ToolResultCorrelation.getToolResultCorrelationForCall(functionCall("call_1"));
        ToolResultCorrelation.Correlation result =
                ToolResultCorrelation.getToolResultCorrelationForResult(functionCallResult("call_1"));
        assertEquals("function_call_result", call.resultType());
        assertEquals(call.resultType(), result.resultType());
        assertEquals(call.id(), result.id());
        assertEquals("[\"function_call_result\",\"call_1\"]",
                ToolResultCorrelation.getToolResultCorrelationKey(call));
        assertNull(ToolResultCorrelation.getToolResultCorrelationForCall(object()));
    }

    @Test
    void completeApprovalGroupsRequireBothSides() {
        assertTrue(SessionItems.hasCompleteApprovalGroups(
                List.of(functionCall("call_1"), functionCallResult("call_1"))));
        assertFalse(SessionItems.hasCompleteApprovalGroups(
                List.of(functionCallResult("call_1"))));
        assertFalse(SessionItems.hasCompleteApprovalGroups(
                List.of(functionCall("call_1"))));
        // An unrelated message between the pair does not break the accounting.
        ObjectNode message = object();
        message.put("type", "message");
        message.put("role", "assistant");
        assertTrue(SessionItems.hasCompleteApprovalGroups(
                List.of(functionCall("call_1"), message, functionCallResult("call_1"))));
    }

    @Test
    void shellOutputsWithoutACompactionIdentityAreIgnored() {
        IntFunction<String> noIds = index -> null;
        assertTrue(SessionItems.hasCompleteApprovalGroups(
                List.of(shellOutput("call_1")), noIds));
        // With an identity the pair must still be complete.
        assertFalse(SessionItems.hasCompleteApprovalGroups(
                List.of(shellCall("call_1"), shellOutput("call_2")),
                index -> "approval-" + index));
        assertTrue(SessionItems.hasCompleteApprovalGroups(
                List.of(shellCall("call_1"), shellOutput("call_1")),
                index -> "approval"));
    }

    @Test
    void arrayComparisonIgnoresKeyOrder() {
        ObjectNode left = object();
        left.put("type", "message");
        left.put("role", "user");
        left.put("content", "hi");
        ObjectNode right = object();
        right.put("content", "hi");
        right.put("role", "user");
        right.put("type", "message");

        assertTrue(SessionItems.sessionItemArraysMatch(List.of(left), List.of(right)));
        assertFalse(SessionItems.sessionItemArraysMatch(List.of(left), List.of()));
        assertFalse(SessionItems.agentItemRangeMatches(
                List.of(left), List.of(right), 1));
        assertFalse(SessionItems.agentItemRangeMatches(
                List.of(left), List.of(right), -1));
    }

    @Test
    void retainedWindowIsOnlyRecordedForTheMatchingPrefix() {
        List<JsonNode> prefix = List.of(functionCall("call_1"), functionCall("call_2"));
        SessionItems.RetainedWindow window = new SessionItems.RetainedWindow(prefix, 3);
        List<JsonNode> items = List.of(
                prefix.get(0), prefix.get(1), functionCallResult("call_1"));

        Object read = new Object();
        SessionItems.recordRetainedWindow(read, items, window);
        assertNotNull(SessionItems.retainedWindow(read));

        Object mismatched = new Object();
        SessionItems.recordRetainedWindow(mismatched,
                List.of(functionCall("other"), prefix.get(1), functionCallResult("call_1")), window);
        assertNull(SessionItems.retainedWindow(mismatched));
    }

    @Test
    void retainedUserMessagesDropTheTrailingRow() {
        List<JsonNode> prefix = List.of(functionCall("call_1"), functionCall("call_2"));
        SessionItems.RetainedWindow window = new SessionItems.RetainedWindow(prefix, 3);
        List<JsonNode> items = List.of(
                prefix.get(0), prefix.get(1), functionCallResult("call_1"));

        Object read = new Object();
        SessionItems.recordRetainedWindow(read, items, window);

        JsonNode historyHead = functionCall("history");
        List<JsonNode> history = List.of(historyHead, functionCall("history_tail"));
        // items(3) - history(2) == prefix(2) - 1
        List<JsonNode> prepared = List.of(historyHead);
        List<JsonNode> retained =
                SessionItems.getRetainedUserMessages(read, items, history, prepared);
        assertNotNull(retained);
        assertEquals(1, retained.size());
        assertSame(prefix.get(0), retained.get(0));

        // A different first prepared item breaks the identity requirement.
        assertNull(SessionItems.getRetainedUserMessages(
                read, items, history, List.of(functionCall("other"))));
    }

    @Test
    void modelVisibleItemsFollowTheCoveredOrder() {
        List<JsonNode> stored = List.of(functionCall("call_1"), functionCallResult("call_1"));
        List<JsonNode> exchange = List.of(
                functionCall("skipped"), functionCall("call_1"), functionCallResult("call_1"));
        List<JsonNode> visible = SessionItems.getModelVisibleSessionItems(
                list -> new ArrayList<>(list), false, stored, exchange);
        assertNotNull(visible);
        assertEquals(2, visible.size());
        assertSame(exchange.get(1), visible.get(0));
        assertSame(exchange.get(2), visible.get(1));

        // A stored row that never appears in the exchange makes coverage impossible.
        assertNull(SessionItems.getModelVisibleSessionItems(
                list -> new ArrayList<>(list), false,
                List.of(functionCall("call_1"), functionCall("call_missing")), exchange));
    }

    @Test
    void reasoningItemIdsAreStrippedOnlyWhenAsked() {
        ObjectNode reasoning = object();
        reasoning.put("type", "reasoning");
        reasoning.put("id", "rs_1");

        assertEquals("rs_1",
                SessionItems.stripReasoningItemIdForPolicy(reasoning, false).get("id").textValue());
        assertNull(SessionItems.stripReasoningItemIdForPolicy(reasoning, true).get("id"));
        // Non-reasoning items keep their ID.
        JsonNode call = functionCall("call_1");
        assertEquals(call, SessionItems.stripReasoningItemIdForPolicy(call, true));
    }

    @Test
    void toolUsageRecorderIsScopedToTheDetailsInstance() {
        Object details = new Object();
        List<io.agenticbox.Model.Usage> seen = new ArrayList<>();
        ToolUsageRecorder.set(details, seen::add);

        assertNotNull(ToolUsageRecorder.get(details));
        assertNull(ToolUsageRecorder.get(new Object()));

        io.agenticbox.Model.Usage usage = new io.agenticbox.Model.Usage(1, 2, 3, 4L, List.of(), List.of(), List.of());
        ToolUsageRecorder.recordToolUsage(details, usage);
        assertEquals(1, seen.size());
        // Unknown details are a no-op rather than a failure.
        ToolUsageRecorder.recordToolUsage(new Object(), usage);
        assertEquals(1, seen.size());
    }
}

