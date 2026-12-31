package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.state.ApprovalRecord;
import io.agenticbox.state.RunState;
import io.agenticbox.state.RunStateSchema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The resume half of the blocked-output contract: which parked checkpoints may still write, and
 * which ones have to start their turn over because their provenance cannot be proven.
 */
class BlockedResumeSafetyTest {

    private static Model.Item functionCall(String callId) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call").put("callId", callId).put("name", "work");
        node.set("arguments", JsonNodeFactory.instance.objectNode());
        return new Model.Item(Model.Kind.TOOL_CALL, callId, "work", node);
    }

    private static Model.Item toolOutput(String callId, String status) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call_result").put("callId", callId).put("name", "work");
        if (status != null) node.put("status", status);
        return new Model.Item(Model.Kind.TOOL_RESULT, callId, "work", node);
    }

    private static Map<String, ApprovalRecord> approved() {
        return Map.of("work", new ApprovalRecord(JsonNodeFactory.instance.booleanNode(true), null,
                Map.of(), null, null));
    }

    private static RunState state(String stepType, int persistedCount, List<Model.Item> items,
                                  List<String> callIds, Map<String, ApprovalRecord> approvals) {
        return new RunState(RunStateSchema.CURRENT_SCHEMA_VERSION, RunStateSchema.JAVA_STATE_DIALECT,
                "config-1", "run-1", 10, 1, persistedCount, stepType, "session-1", 0L, items, null,
                callIds, Model.Usage.ZERO, List.of(), List.of(), List.of(), List.of(), approvals,
                Map.of(), List.of(), null, null);
    }

    @Test
    void onlyAnAnsweredApprovalThatProducedOutputDefersItsItems() {
        var withOutput = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), functionCall("c1"), toolOutput("c1", "completed")),
                List.of("c1"), approved());
        var withoutApproval = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), functionCall("c1"), toolOutput("c1", "completed")),
                List.of("c1"), Map.of());

        assertTrue(BlockedResumeSafety.shouldDeferInterruptedSessionItems(withOutput, true, false));
        // Without a recorded approval there is no output-bearing checkpoint to protect.
        assertFalse(BlockedResumeSafety.shouldDeferInterruptedSessionItems(withoutApproval, true, false));
        // A behavior that runs the model again keeps the output and needs no deferral either.
        assertFalse(BlockedResumeSafety.shouldDeferInterruptedSessionItems(withOutput, true, true));
        // Nor does a checkpoint parked without output guardrails.
        assertFalse(BlockedResumeSafety.shouldDeferInterruptedSessionItems(withOutput, false, false));
    }

    @Test
    void withoutASessionTheDeferredTurnRestartsItsWrite() {
        var parked = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), functionCall("c1"), toolOutput("c1", "completed")),
                List.of("c1"), approved());

        var resumed = BlockedResumeSafety.assertResumedSessionOutputGuardrailSafety(
                parked, true, false, null);

        // Nothing can acknowledge those items, so the turn writes them itself.
        assertEquals(0, resumed.persistedItemCountOrZero());
    }

    @Test
    void aSessionResumeAcceptsTheCallsItAlreadyPersisted() {
        var parked = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 2,
                List.of(Model.Item.user("start"), functionCall("c1"), toolOutput("c1", "completed")),
                List.of("c1"), approved());

        var resumed = BlockedResumeSafety.assertResumedSessionOutputGuardrailSafety(
                parked, true, false, "session-1");

        // The persisted item is the response's own function call and the first output is the first
        // item still owed, so the ownership is proven and the count stands.
        assertEquals(2, resumed.persistedItemCountOrZero());
    }

    @Test
    void aSessionResumeRefusesPersistedItemsItCannotAttribute() {
        var outputAlreadyPersisted = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 3,
                List.of(Model.Item.user("start"), functionCall("c1"), toolOutput("c1", "completed")),
                List.of("c1"), approved());
        var unknownCall = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), functionCall("c9"), toolOutput("c9", "completed")),
                List.of("c1"), approved());

        var persistedOutput = assertThrows(UserError.class,
                () -> BlockedResumeSafety.assertResumedSessionOutputGuardrailSafety(
                        outputAlreadyPersisted, true, false, "session-1"));
        assertEquals(BlockedResumeSafety.OUTPUT_BEARING_APPROVAL_ERROR, persistedOutput.getMessage());
        assertThrows(UserError.class, () -> BlockedResumeSafety
                .assertResumedSessionOutputGuardrailSafety(unknownCall, true, false, "session-1"));
    }

    @Test
    void aSerializedDeferringCheckpointReportsEveryLostPieceOfItsResponse() {
        var proven = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), functionCall("c1"), toolOutput("c1", "completed")),
                List.of("c1"), approved());
        // The response survived: one function call of this turn, with an executed output behind it.
        assertEquals(List.of(), BlockedResumeSafety.serializedProvenanceReasons(proven));
        assertDoesNotThrow(() -> BlockedResumeSafety.assertSerializedProvenance(proven, true, false));

        var noResponse = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), toolOutput("c1", "completed")),
                List.of("c1"), approved());
        var notOnlyCalls = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), functionCall("c1"), Model.Item.assistant(Agent.json("hi"))),
                List.of("c1"), approved());
        var otherCall = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, 1,
                List.of(Model.Item.user("start"), functionCall("c9"), functionCall("c1")),
                List.of("c1"), approved());

        assertEquals(List.of(BlockedResumeSafety.REASON_MISSING_RESPONSE_OUTPUT,
                        BlockedResumeSafety.REASON_UNPROVEN_GENERATED_ITEM_RANGE),
                BlockedResumeSafety.serializedProvenanceReasons(noResponse));
        assertTrue(BlockedResumeSafety.serializedProvenanceReasons(notOnlyCalls)
                .contains(BlockedResumeSafety.REASON_NON_FUNCTION_RESPONSE_ITEM));
        // A call of this response is there but nothing shows an executed output behind it yet.
        assertTrue(BlockedResumeSafety.serializedProvenanceReasons(otherCall)
                .contains(BlockedResumeSafety.REASON_MISSING_GUARDRAIL_RESULT_BOUNDARY));

        var refusal = assertThrows(UserError.class, () -> BlockedResumeSafety
                .assertSerializedProvenance(noResponse, true, false));
        assertTrue(refusal.getMessage().startsWith(BlockedResumeSafety.SERIALIZED_PROVENANCE_PREFIX));
        assertTrue(refusal.getMessage().endsWith(BlockedResumeSafety.SERIALIZED_PROVENANCE_SUFFIX));
        // A checkpoint that does not defer owes no such proof.
        assertDoesNotThrow(() -> BlockedResumeSafety.assertSerializedProvenance(noResponse, false, false));
    }

    @Test
    void aTerminalOutputWithoutProvenanceIsRefused() {        var terminal = state(RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT, 2,
                List.of(Model.Item.user("start"), functionCall("c1"), toolOutput("c1", "completed")),
                List.of("c1"), approved());

        var refusal = assertThrows(UserError.class, () -> BlockedResumeSafety
                .assertResumedSessionOutputGuardrailSafety(terminal, true, false, "session-1"));

        assertEquals(BlockedResumeSafety.TERMINAL_OUTPUT_PROVENANCE_ERROR, refusal.getMessage());
        // Without output guardrails the same checkpoint resumes, because nothing can have been
        // blocked on the way out.
        assertEquals(2, BlockedResumeSafety.assertResumedSessionOutputGuardrailSafety(
                terminal, false, false, "session-1").persistedItemCountOrZero());
    }
}
