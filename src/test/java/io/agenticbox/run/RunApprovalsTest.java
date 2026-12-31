package io.agenticbox.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.approval.ApprovalRecord;
import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.tool.invocation.ToolInvocations;
import io.agenticbox.types.ModelItem;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Approval state machine parity: {@code runContext.ts} lookups plus {@code toolInvocation.ts}. */
class RunApprovalsTest {

    private static final Agent AGENT = Agent.builder("main").build();

    private static ModelItem.FunctionCallItem call(String callId, String name, String arguments) {
        return new ModelItem.FunctionCallItem(
                "item_" + callId, callId, name, null, "completed", arguments, null, null);
    }

    private static JsonNode json(ModelItem item) {
        return item.toJson();
    }

    @Test
    void validateToolInvocationRejectsMissingCallId() {
        RunApprovals approvals = new RunApprovals();
        ModelItem.FunctionCallItem noId = new ModelItem.FunctionCallItem(
                "item_x", "", "my_tool", null, "completed", "{}", null, null);
        ModelBehaviorException error = assertThrows(ModelBehaviorException.class,
                () -> approvals.validateToolInvocation(AGENT, "my_tool", json(noId)));
        assertTrue(error.getMessage().contains("non-empty call ID"));

        RunApprovals.Invocation invocation =
                approvals.validateToolInvocation(AGENT, "my_tool", json(call("call_1", "my_tool", "{}")));
        assertEquals("call_1", invocation.callId());
        assertNotNull(invocation.fingerprint());
    }

    @Test
    void reusingADecidedCallIdForAnotherInvocationFailsClosed() {
        RunApprovals approvals = new RunApprovals();
        approvals.recordInvocation(AGENT, "call_1", "fingerprint-a");
        approvals.validateAgentApprovalInvocation(AGENT, "call_1", "fingerprint-a");
        ModelBehaviorException error = assertThrows(ModelBehaviorException.class,
                () -> approvals.validateAgentApprovalInvocation(AGENT, "call_1", "fingerprint-b"));
        assertTrue(error.getMessage().contains("call_1"));
        assertTrue(error.getMessage().contains("reused"));
    }

    @Test
    void registerFunctionCallBindsPerCallOnce() {
        RunApprovals approvals = new RunApprovals();
        assertNull(approvals.registerFunctionCall(AGENT, "call_1", false));

        String token = approvals.registerFunctionCall(AGENT, "call_1", true);
        assertNotNull(token);
        assertEquals(token, approvals.mcpApprovalCalls(AGENT).get("call_1").binding());

        // Same binding again is a no-op, not an error.
        assertNull(approvals.registerFunctionCall(AGENT, "call_1", true, token));
        // A different binding for the same call ID is a model behaviour error.
        assertThrows(ModelBehaviorException.class,
                () -> approvals.registerFunctionCall(AGENT, "call_1", true, "other-binding"));
        assertThrows(ModelBehaviorException.class,
                () -> approvals.registerFunctionCall(AGENT, "call_1", true));
    }

    @Test
    void registerFunctionCallRejectsCallIdWithAnExistingDecision() {
        RunApprovals approvals = new RunApprovals();
        approvals.recordInvocation(AGENT, "call_2", "fingerprint");
        ModelBehaviorException error = assertThrows(ModelBehaviorException.class,
                () -> approvals.registerFunctionCall(AGENT, "call_2", true));
        assertEquals("A local MCP approval requires a fresh tool call ID.", error.getMessage());
    }

    @Test
    void perCallDecisionsNeverInheritABlanketGrantButHonorStandingRejection() {
        RunApprovals approvals = new RunApprovals();
        approvals.setFunctionApproval(AGENT, "my_tool", ApprovalRecord.approveAll());
        assertEquals(Boolean.TRUE,
                approvals.isToolApproved("my_tool", "call_1", true, AGENT));

        // Once the call ID is registered as a per-call MCP call, the blanket grant no longer applies.
        approvals.registerFunctionCall(AGENT, "call_1", true);
        assertNull(approvals.isToolApproved("my_tool", "call_1", true, AGENT));

        approvals.setFunctionApproval(AGENT, "other_tool", ApprovalRecord.rejectAll());
        approvals.registerFunctionCall(AGENT, "call_9", true);
        assertEquals(Boolean.FALSE,
                approvals.isToolApproved("other_tool", "call_9", true, AGENT));
    }

    @Test
    void exactPerCallDecisionWinsOnceTheInvocationIsDecided() {
        RunApprovals approvals = new RunApprovals();
        approvals.registerFunctionCall(AGENT, "call_1", true);
        approvals.setFunctionApproval(AGENT, "my_tool",
                ApprovalRecord.builder().addApproved("call_1").build());

        // The record exists but the invocation has not been bound to a fingerprint yet.
        assertNull(approvals.isToolApproved("my_tool", "call_1", true, AGENT));

        RunApprovals.Invocation invocation =
                approvals.validateToolInvocation(AGENT, "my_tool", json(call("call_1", "my_tool", "{}")));
        approvals.recordInvocation(AGENT, invocation.callId(), invocation.fingerprint());
        // A pending per-call approval only counts once the live decision is recorded.
        approvals.setMcpCallLiveDecision(AGENT, "call_1", true);
        assertEquals(Boolean.TRUE,
                approvals.isToolApproved("my_tool", "call_1", true, AGENT));
    }

    @Test
    void functionRejectionMessageFallsBackToTheStickyMessage() {
        RunApprovals approvals = new RunApprovals();
        approvals.setFunctionApproval(AGENT, "my_tool", ApprovalRecord.builder()
                .addRejected("call_1")
                .putMessage("call_1", "call rejected by reviewer")
                .build());
        assertEquals("call rejected by reviewer",
                approvals.getFunctionRejectionMessage("my_tool", "call_1", AGENT));
        assertNull(approvals.getFunctionRejectionMessage("my_tool", "call_2", AGENT));

        approvals.setFunctionApproval(AGENT, "blocked_tool", ApprovalRecord.builder()
                .rejected(true)
                .stickyRejectMessage("this tool is blocked")
                .build());
        assertEquals("this tool is blocked",
                approvals.getFunctionRejectionMessage("blocked_tool", "call_3", AGENT));
    }

    @Test
    void toolInvocationRejectionMessageUsesExactThenStickyRecords() {
        RunApprovals approvals = new RunApprovals();
        ModelItem.FunctionCallItem item = call("call_1", "my_tool", "{}");
        approvals.setFunctionApproval(AGENT, "my_tool", ApprovalRecord.builder()
                .addRejected("call_1")
                .putMessage("call_1", "exact rejection")
                .build());
        RunApprovals.Invocation invocation =
                approvals.validateToolInvocation(AGENT, "my_tool", json(item));
        approvals.recordInvocation(AGENT, invocation.callId(), invocation.fingerprint());
        assertEquals("exact rejection",
                approvals.getToolInvocationRejectionMessage(AGENT, "my_tool", json(item)));
        // A different tool name for the same call ID is a different invocation: the guard fires.\n        assertThrows(ModelBehaviorException.class,\n                () -> approvals.getToolInvocationRejectionMessage(AGENT, "unrelated_tool", json(item)));
    }

    @Test
    void stickyRejectionAppliesWithoutABinding() {
        RunApprovals approvals = new RunApprovals();
        ModelItem.FunctionCallItem item = call("call_7", "my_tool", "{}");
        approvals.setFunctionApproval(AGENT, "my_tool", ApprovalRecord.builder()
                .rejected(true)
                .stickyRejectMessage("tool-wide rejection")
                .build());
        assertEquals("tool-wide rejection",
                approvals.getToolInvocationRejectionMessage(AGENT, "my_tool", json(item)));
        assertEquals(Boolean.FALSE,
                approvals.resolveToolInvocationApproval(AGENT, "my_tool", json(item)));
    }

    @Test
    void clearMcpApprovalCallsDropsCallsInvocationsAndPerCallDecisions() {
        RunApprovals approvals = new RunApprovals();
        String token = approvals.registerFunctionCall(AGENT, "call_1", true);
        RunApprovals.Invocation invocation =
                approvals.validateToolInvocation(AGENT, "my_tool", json(call("call_1", "my_tool", "{}")));
        approvals.recordInvocation(AGENT, invocation.callId(), invocation.fingerprint());
        approvals.setFunctionApproval(AGENT, "my_tool", ApprovalRecord.builder()
                .addApproved("call_1")
                .addApproved("call_keep")
                .build());

        Map<String, String> bindings = new LinkedHashMap<>();
        bindings.put(token, invocation.fingerprint());
        approvals.clearMcpApprovalCalls(bindings);

        assertNull(approvals.mcpApprovalCalls(AGENT));
        assertNull(approvals.invocationFingerprint(AGENT, "call_1"));
        // The decided call is forgotten, the untouched per-call approval survives.
        assertEquals(Boolean.TRUE,
                approvals.isToolApproved("my_tool", "call_keep", true, AGENT));
        assertNull(approvals.isToolApproved("my_tool", "call_1", true, AGENT));
    }

    @Test
    void clearMcpApprovalCallsIgnoresUnknownBindingsAndEmptyMaps() {
        RunApprovals approvals = new RunApprovals();
        approvals.registerFunctionCall(AGENT, "call_1", true);
        approvals.clearMcpApprovalCalls(Map.of());
        assertNotNull(approvals.mcpApprovalCalls(AGENT));

        Map<String, String> bindings = new LinkedHashMap<>();
        bindings.put("unknown-binding", "fingerprint");
        approvals.clearMcpApprovalCalls(bindings);
        assertNotNull(approvals.mcpApprovalCalls(AGENT));
    }

    @Test
    void bindMcpApprovalRequestsBindsBothItemsForAPendingCall() {
        RunApprovals approvals = new RunApprovals();
        RunToolApprovalItem trusted = new RunToolApprovalItem(call("call_1", "my_tool", "{}"), AGENT);
        RunToolApprovalItem request = new RunToolApprovalItem(call("call_1", "my_tool", "{}"), AGENT);

        // No pending call yet: nothing is bound and nothing is claimed.
        assertFalse(ToolInvocations.bindMcpApprovalRequests(approvals, trusted, request));
        assertNull(approvals.mcpApprovalRequestBinding(request));

        String token = approvals.registerFunctionCall(AGENT, "call_1", true);
        assertTrue(ToolInvocations.bindMcpApprovalRequests(approvals, trusted, request));
        assertEquals(token, approvals.mcpApprovalRequestBinding(trusted));
        assertEquals(token, approvals.mcpApprovalRequestBinding(request));
    }

    @Test
    void toolInvocationsValidateWithCanonicalAndHandoffNames() {
        RunApprovals approvals = new RunApprovals();
        String stateKey = RunApprovals.functionToolLookupKey("my_tool", null);
        ToolInvocations.ValidatedInvocation validated = ToolInvocations.validateToolInvocationApproval(
                approvals, AGENT, stateKey, "my_tool", json(call("call_1", "my_tool", "{}")));
        assertEquals("call_1", validated.callId());

        ToolInvocations.ValidatedInvocation handoff = ToolInvocations.validateHandoffToolInvocation(
                approvals, AGENT, "triage", json(call("call_2", "transfer_to_triage", "{}")));
        assertEquals("call_2", handoff.callId());
        assertEquals("handoff:triage", ToolInvocations.getHandoffToolInvocationName("triage"));
    }

    @Test
    void toolInvocationApprovalReadsTheAgentRecords() {
        RunApprovals approvals = new RunApprovals();
        approvals.setFunctionApproval(AGENT, RunApprovals.functionToolLookupKey("my_tool", null),
                ApprovalRecord.approveAll());
        JsonNode item = json(call("call_1", "my_tool", "{}"));
        assertEquals(Boolean.TRUE, ToolInvocations.getToolInvocationApproval(
                approvals, AGENT, RunApprovals.functionToolLookupKey("my_tool", null),
                "my_tool", item));
        assertNull(ToolInvocations.getToolInvocationRejectionMessage(
                approvals, AGENT, null, "my_tool", item));
    }

    @Test
    void registerFunctionToolInvocationFollowsThePerCallFlag() {
        RunApprovals approvals = new RunApprovals();
        assertNull(ToolInvocations.registerFunctionToolInvocation(
                approvals, AGENT, false, "call_1"));
        assertNotNull(ToolInvocations.registerFunctionToolInvocation(
                approvals, AGENT, true, "call_2"));
    }

    @Test
    void legacyStateKeysDecodeToQualifiedNames() {
        assertEquals("my_tool", RunApprovals.legacyStateKeyFromStateKey(
                RunApprovals.functionToolLookupKey("my_tool", null)));
        assertEquals("ns.my_tool", RunApprovals.legacyStateKeyFromStateKey(
                RunApprovals.functionToolLookupKey("my_tool", "ns")));
        assertNull(RunApprovals.legacyStateKeyFromStateKey("plain-name"));
        assertNull(RunApprovals.legacyStateKeyFromStateKey("[\"unknown\",\"x\"]"));
    }
}

