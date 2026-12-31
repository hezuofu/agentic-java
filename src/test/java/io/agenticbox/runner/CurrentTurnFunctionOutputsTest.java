package io.agenticbox.runner;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.state.ToolInvocationLedger;
import io.agenticbox.tool.invocation.ToolInvocationFingerprint;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link CurrentTurnFunctionOutputs}, mirroring the reference's
 * {@code getCurrentTurnFunctionOutputs} boundary search: only results past the latest response's
 * request boundary count, and only when the ledger and the model's own call order agree.
 */
class CurrentTurnFunctionOutputsTest {

    private static final String AGENT = "scout";

    private static Model.Item call(String callId, String name) {
        return callWithArguments(callId, name, "{}");
    }

    private static Model.Item callWithArguments(String callId, String name, String arguments) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "function_call");
        payload.put("callId", callId);
        payload.put("name", name);
        payload.put("arguments", arguments);
        return new Model.Item(Model.Kind.TOOL_CALL, callId, name, json(payload));
    }

    private static Model.Item result(String callId, String name) {
        return result(callId, name, "completed");
    }

    private static Model.Item result(String callId, String name, String status) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "function_call_result");
        payload.put("callId", callId);
        payload.put("name", name);
        payload.put("output", "out");
        if (status != null) payload.put("status", status);
        return new Model.Item(Model.Kind.TOOL_RESULT, callId, name, json(payload));
    }

    private static Model.Item resultWithExecution(String callId, String name) {
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) result(callId, name, null).data();
        node.put("executionStatus", "executed");
        return new Model.Item(Model.Kind.TOOL_RESULT, callId, name, node);
    }

    private static Model.Item message(String text) {
        return Model.Item.assistant(json(text));
    }

    private static String fingerprint(Model.Item call, String toolName) {
        return ToolInvocationFingerprint.getToolInvocationFingerprint(toolName,
                ItemBridge.protocolJson(call));
    }

    private static ToolInvocationLedger ledgerWith(Model.Item call, String toolName) {
        var ledger = new ToolInvocationLedger();
        String fingerprint = fingerprint(call, toolName);
        ledger.observe(AGENT, call.id(), fingerprint);
        ledger.complete(AGENT, call.id());
        return ledger;
    }

    private static CurrentTurnFunctionOutputs.Routing routing(Model.Item... calls) {
        return new CurrentTurnFunctionOutputs.Routing(List.of(calls), List.of(calls), List.of(),
                List.of());
    }

    @Test
    void aCommittedResultPastTheRequestBoundaryIsAuthoritative() {
        var call = call("call-1", "publish");
        var outputs = CurrentTurnFunctionOutputs.current(
                List.of(call, message("working"), result("call-1", "publish")),
                routing(call), ledgerWith(call, "publish"), AGENT, List.of(call));

        assertEquals(1, outputs.size());
        assertEquals("out", outputs.get("call-1").data().get("output").asText());
    }

    @Test
    void aResultBeforeTheLatestRequestBelongsToAnEarlierTurn() {
        var call = call("call-1", "publish");
        var outputs = CurrentTurnFunctionOutputs.current(
                List.of(result("call-0", "publish"), call, message("working")),
                routing(call), ledgerWith(call, "publish"), AGENT, List.of(call));

        assertEquals(Map.of(), outputs, "no result sits past the boundary this response opened");
    }

    @Test
    void routingWithoutRequestsFindsNoBoundary() {
        var call = call("call-1", "publish");
        var empty = new CurrentTurnFunctionOutputs.Routing(List.of(), List.of(call), List.of(),
                List.of());
        var outputs = CurrentTurnFunctionOutputs.current(
                List.of(call, result("call-1", "publish")), empty, ledgerWith(call, "publish"),
                AGENT, List.of(call));

        assertEquals(Map.of(), outputs);
    }

    @Test
    void anUncommittedCallContributesNothing() {
        var call = call("call-1", "publish");
        var outputs = CurrentTurnFunctionOutputs.current(
                List.of(call, result("call-1", "publish")), routing(call),
                new ToolInvocationLedger(), AGENT, List.of(call));

        assertEquals(Map.of(), outputs, "no completion evidence means no authoritative output");
    }

    @Test
    void aRoutedCallWhoseFingerprintDisagreesClearsEverything() {
        var call = call("call-1", "publish");
        var shifted = callWithArguments("call-1", "publish", "{\"payload\":1}");
        var ledger = ledgerWith(call, "publish");

        var outputs = CurrentTurnFunctionOutputs.current(
                List.of(call, result("call-1", "publish")),
                new CurrentTurnFunctionOutputs.Routing(List.of(call), List.of(shifted), List.of(),
                        List.of()),
                ledger, AGENT, List.of(call));

        assertEquals(Map.of(), outputs,
                "a restored call that no longer matches its completion cannot be reported as done");
    }

    @Test
    void aMissingToolPlaceholderIsSkippedWhileOtherEvidenceClearsTheBatch() {
        var call = call("call-1", "absent");
        var ledger = ledgerWith(call, "absent");
        var missingRouting = new CurrentTurnFunctionOutputs.Routing(
                List.of(call), List.of(), List.of(call), List.of());

        assertEquals(Map.of(), CurrentTurnFunctionOutputs.current(
                List.of(call, result("call-1", "absent")), missingRouting, ledger, AGENT,
                List.of(call)), "the executor that answers a missing tool did not run");

        assertEquals(Map.of(), CurrentTurnFunctionOutputs.current(
                List.of(call, resultWithExecution("call-1", "absent")), missingRouting, ledger,
                AGENT, List.of(call)),
                "an executed result for an unrouted call cannot be corroborated, so nothing is safe");
    }

    @Test
    void anotherCallsResultSurvivesAMissingToolPlaceholder() {
        var publish = call("call-1", "publish");
        var absent = call("call-2", "absent");
        var ledger = ledgerWith(publish, "publish");
        ledger.observe(AGENT, "call-2", fingerprint(absent, "absent"));
        ledger.complete(AGENT, "call-2");
        var routing = new CurrentTurnFunctionOutputs.Routing(
                List.of(publish, absent), List.of(publish), List.of(absent), List.of());

        var outputs = CurrentTurnFunctionOutputs.current(
                List.of(publish, absent, result("call-1", "publish"), result("call-2", "absent")),
                routing, ledger, AGENT, List.of(publish, absent));

        assertEquals(List.of("call-1"), new java.util.ArrayList<>(outputs.keySet()),
                "the placeholder answers a separate executor, so it neither counts nor spoils the rest");
    }

    @Test
    void theModelResponseMustCorroborateTheGeneratedOrder() {
        var first = call("call-1", "publish");
        var second = call("call-2", "archive");
        var ledger = ledgerWith(first, "publish");
        ledger.observe(AGENT, "call-2", fingerprint(second, "archive"));
        ledger.complete(AGENT, "call-2");

        var generated = List.of(first, second,
                result("call-1", "publish"), result("call-2", "archive"));
        var twoCallRouting = new CurrentTurnFunctionOutputs.Routing(List.of(first, second),
                List.of(first, second), List.of(), List.of());

        assertEquals(2, CurrentTurnFunctionOutputs.current(generated, twoCallRouting, ledger, AGENT,
                List.of(first, second)).size());

        assertEquals(Map.of(), CurrentTurnFunctionOutputs.current(generated, twoCallRouting, ledger,
                AGENT, List.of(second, first)),
                "a response that names the calls in another order cannot vouch for them");
    }

    @Test
    void aProgramOwnedResultIsNotFinalizable() {
        var call = call("call-1", "publish");
        var programResult = result("call-1", "publish");
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) programResult.data();
        node.set("caller", json(Map.of("type", "program", "callerId", "prog-1")));
        var owned = new Model.Item(Model.Kind.TOOL_RESULT, "call-1", "publish", node);

        var finalizable = CurrentTurnFunctionOutputs.finalizable(List.of(call, owned),
                routing(call), ledgerWith(call, "publish"), AGENT, List.of(call));

        assertEquals(Map.of(), finalizable, "a program answers for its own calls");
    }

    @Test
    void anIncompleteDirectResultKeepsTheBatchFromEnding() {
        var call = call("call-1", "publish");
        var incomplete = result("call-1", "publish", "incomplete");

        var finalizable = CurrentTurnFunctionOutputs.finalizable(List.of(call, incomplete),
                routing(call), ledgerWith(call, "publish"), AGENT, List.of(call));

        assertEquals(Map.of(), finalizable);
    }

    @Test
    void interruptedCallbacksOnlyCountAtAnInterruptionUnderFunctionToolUse() {
        var call = call("call-1", "publish");
        var generated = List.of(call, result("call-1", "publish"));
        var ledger = ledgerWith(call, "publish");
        var routing = routing(call);

        assertEquals(Map.of(), CurrentTurnFunctionOutputs.interruptedCallbackOutputs(false, true,
                routing, generated, ledger, AGENT, List.of(call)));
        assertEquals(Map.of(), CurrentTurnFunctionOutputs.interruptedCallbackOutputs(true, false,
                routing, generated, ledger, AGENT, List.of(call)));
        assertEquals(1, CurrentTurnFunctionOutputs.interruptedCallbackOutputs(true, true, routing,
                generated, ledger, AGENT, List.of(call)).size());
    }

    @Test
    void aPendingHandoffBlocksCallbackOutputsAndEarlyStop() {
        var call = call("call-1", "publish");
        var handoffCall = call("handoff-1", "transfer_to_reporter");
        var routing = new CurrentTurnFunctionOutputs.Routing(
                List.of(call, handoffCall), List.of(call), List.of(),
                List.of(new CurrentTurnFunctionOutputs.HandoffCall(handoffCall, "transfer_to_reporter")));
        var generated = List.of(call, handoffCall, result("call-1", "publish"));
        var ledger = ledgerWith(call, "publish");

        assertEquals(Map.of(), CurrentTurnFunctionOutputs.interruptedCallbackOutputs(true, true,
                routing, generated, ledger, AGENT, List.of(call)));
        assertFalse(CurrentTurnFunctionOutputs.completedToolMayStopResume(List.of("publish"), routing,
                generated, ledger, AGENT, List.of(call)),
                "a handoff still waiting to run keeps the run going");
    }

    @Test
    void aStartingToolMayStopTheRunOnlyWithItsOwnCommittedResult() {
        var call = call("call-1", "publish");
        var generated = List.of(call, result("call-1", "publish"));
        var ledger = ledgerWith(call, "publish");
        var routing = routing(call);

        assertTrue(CurrentTurnFunctionOutputs.completedToolMayStopResume(List.of("publish"), routing,
                generated, ledger, AGENT, List.of(call)));
        assertFalse(CurrentTurnFunctionOutputs.completedToolMayStopResume(List.of("archive"), routing,
                generated, ledger, AGENT, List.of(call)));
        assertFalse(CurrentTurnFunctionOutputs.completedToolMayStopResume(List.of("catalog.publish"),
                routing, generated, ledger, AGENT, List.of(call)),
                "a namespaced name does not match a bare call");
        assertFalse(CurrentTurnFunctionOutputs.completedToolMayStopResume(List.of("publish"), null,
                generated, ledger, AGENT, List.of(call)));
    }
}
