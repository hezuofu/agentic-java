package io.agenticbox.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.ModelBehaviorException;
import org.junit.jupiter.api.Test;

/**
 * Pins the duplicate-execution guard in {@link ToolInvocationLedger}, mirroring the reference's
 * {@code _preflightToolInvocation} / {@code _observeToolInvocation} / {@code _commitToolInvocations}
 * bookkeeping: a call id may start once, commit once, and never change identity afterwards.
 */
class ToolInvocationLedgerTest {

    private static final String SCOUT = "scout";
    private static final String REPORTER = "reporter";

    @Test
    void aFreshInvocationIsNotAlreadyCompleted() {
        var ledger = new ToolInvocationLedger();
        assertFalse(ledger.observe(SCOUT, "call-1", "fp-1"));
        assertEquals("fp-1", ledger.observedFingerprint(SCOUT, "call-1").orElseThrow());
        assertTrue(ledger.completedFingerprint(SCOUT, "call-1").isEmpty());
        assertFalse(ledger.isEmpty());
    }

    @Test
    void observingTheSameInvocationTwiceIsIdempotent() {
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");
        assertFalse(ledger.observe(SCOUT, "call-1", "fp-1"),
                "the same invocation is still unknown until its output commits");
        assertEquals(1, ledger.observedFor(SCOUT).size());
    }

    @Test
    void aCommittedInvocationReportsItselfRatherThanRunningAgain() {
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");
        assertEquals("fp-1", ledger.complete(SCOUT, "call-1").orElseThrow());

        assertTrue(ledger.observe(SCOUT, "call-1", "fp-1"),
                "a resumed turn must know the effect already happened");
        assertEquals("fp-1", ledger.completedFingerprint(SCOUT, "call-1").orElseThrow());
    }

    @Test
    void onlyAnObservedInvocationCanCommit() {
        var ledger = new ToolInvocationLedger();
        assertTrue(ledger.complete(SCOUT, "call-1").isEmpty(),
                "an unknown call id contributes no evidence");
        assertTrue(ledger.completedFor(SCOUT).isEmpty());
    }

    @Test
    void reusingACallIdForADifferentCommittedInvocationFails() {
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");
        ledger.complete(SCOUT, "call-1");

        var failure = assertThrows(ModelBehaviorException.class,
                () -> ledger.observe(SCOUT, "call-1", "fp-2"));
        assertEquals("Tool call ID call-1 was reused for a different invocation after its output was committed.",
                failure.getMessage());
    }

    @Test
    void reusingACallIdWithinTheRunFailsBeforeAnySideEffect() {
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");

        var failure = assertThrows(ModelBehaviorException.class,
                () -> ledger.observe(SCOUT, "call-1", "fp-2"));
        assertEquals("Tool call ID call-1 was reused for different tool invocations in the same run.",
                failure.getMessage());
    }

    @Test
    void preflightValidatesWithoutRecording() {
        var ledger = new ToolInvocationLedger();
        assertFalse(ledger.preflight(SCOUT, "call-1", "fp-1"));
        assertTrue(ledger.observedFingerprint(SCOUT, "call-1").isEmpty(),
                "a preflight is not an observation");
    }

    @Test
    void anAmbiguousCallIdNeverRuns() {
        var ledger = new ToolInvocationLedger();
        ledger.markAmbiguous(SCOUT, "call-1");

        assertTrue(ledger.isAmbiguous(SCOUT, "call-1"));
        var failure = assertThrows(ModelBehaviorException.class,
                () -> ledger.observe(SCOUT, "call-1", "fp-1"));
        assertEquals("Tool call ID call-1 has ambiguous invocation history and cannot be executed safely.",
                failure.getMessage());
    }

    @Test
    void bookkeepingIsPerAgent() {
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");
        ledger.complete(SCOUT, "call-1");

        assertFalse(ledger.observe(REPORTER, "call-1", "fp-2"),
                "another agent's reuse of the same call id is its own invocation");
        assertTrue(ledger.completedFingerprint(REPORTER, "call-1").isEmpty());
        assertEquals("fp-1", ledger.completedFingerprint(SCOUT, "call-1").orElseThrow());
    }

    @Test
    void clearingOneAgentLeavesTheOthersAlone() {
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");
        ledger.complete(SCOUT, "call-1");
        ledger.markAmbiguous(SCOUT, "call-2");
        ledger.restoreCompleted(REPORTER, "call-1", "fp-9");

        ledger.clear(SCOUT);

        assertEquals(false, ledger.isAmbiguous(SCOUT, "call-2"));
        assertTrue(ledger.completedFingerprint(SCOUT, "call-1").isEmpty());
        assertEquals("fp-9", ledger.completedFingerprint(REPORTER, "call-1").orElseThrow());
    }

    @Test
    void anEmptyLedgerSaysSo() {
        assertTrue(new ToolInvocationLedger().isEmpty());
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");
        assertFalse(ledger.isEmpty());
        ledger.clear(SCOUT);
        assertTrue(ledger.isEmpty(), "reading an agent does not create bookkeeping");
    }

    @Test
    void evidencePairsTravelWithTheCompletionAndAreDroppedByClear() {
        var ledger = new ToolInvocationLedger();
        var call = new io.agenticbox.Model.Item(io.agenticbox.Model.Kind.TOOL_CALL, "call-1", "write",
                io.agenticbox.Agent.json(java.util.Map.of()));
        var result = new io.agenticbox.Model.Item(io.agenticbox.Model.Kind.TOOL_RESULT, "call-1", "write",
                io.agenticbox.Agent.json("written"));

        ledger.observe(SCOUT, "call-1", "fp-1");
        ledger.complete(SCOUT, "call-1");
        ledger.recordEvidence(SCOUT, "call-1", java.util.List.of(call, result));

        var pair = ledger.evidenceFor(SCOUT, "call-1");
        assertEquals(2, pair.size(), "the call item and the output that committed it");
        assertEquals(call, pair.get(0));
        assertEquals(result, pair.get(1));
        assertTrue(ledger.evidenceFor(SCOUT, "call-2").isEmpty(), "an unknown call id has no evidence");
        assertTrue(ledger.evidenceFor(REPORTER, "call-1").isEmpty(), "evidence is per agent");

        ledger.clear(SCOUT);
        assertTrue(ledger.evidenceFor(SCOUT, "call-1").isEmpty(), "clearing an agent drops its evidence");
    }

    @Test
    void completedFingerprintsSurviveARoundTripThroughRunState() {
        var ledger = new ToolInvocationLedger();
        ledger.observe(SCOUT, "call-1", "fp-1");
        ledger.complete(SCOUT, "call-1");
        ledger.restoreCompleted(REPORTER, "call-2", "fp-2");

        var restored = new ToolInvocationLedger();
        restored.restoreCompletedFromJson(ledger.completedToJson(),
                java.util.Set.of(SCOUT, REPORTER));

        assertEquals("fp-1", restored.completedFingerprint(SCOUT, "call-1").orElseThrow());
        assertEquals("fp-2", restored.completedFingerprint(REPORTER, "call-2").orElseThrow());
        // Nothing that never observed the call id is pinned, so it may still run.
        assertTrue(restored.observedFingerprint(SCOUT, "call-1").isEmpty());
    }

    @Test
    void ambiguousCallIdsSurviveARoundTripThroughRunState() {
        var ledger = new ToolInvocationLedger();
        ledger.markAmbiguous(SCOUT, "call-2");
        ledger.markAmbiguous(SCOUT, "call-1");

        var restored = new ToolInvocationLedger();
        restored.restoreAmbiguousFromJson(ledger.ambiguousToJson(), java.util.Set.of(SCOUT));

        assertTrue(restored.isAmbiguous(SCOUT, "call-1"));
        assertTrue(restored.isAmbiguous(SCOUT, "call-2"));
        var failure = assertThrows(ModelBehaviorException.class,
                () -> restored.observe(SCOUT, "call-1", "fp-1"));
        assertEquals("Tool call ID call-1 has ambiguous invocation history and cannot be executed safely.",
                failure.getMessage());
    }

    @Test
    void restoredOwnershipMustBelongToTheCurrentAgentGraph() {
        var ledger = new ToolInvocationLedger();
        ledger.restoreCompleted(SCOUT, "call-1", "fp-1");

        var unknownAgent = assertThrows(io.agenticbox.error.UserError.class,
                () -> new ToolInvocationLedger().restoreCompletedFromJson(ledger.completedToJson(),
                        java.util.Set.of(REPORTER)));
        assertEquals("RunState contains invalid completed tool invocation ownership for the current agent graph.",
                unknownAgent.getMessage());

        var duplicated = ledger.completedToJson();
        duplicated.add(duplicated.get(0).deepCopy());
        var repeatedAgent = assertThrows(io.agenticbox.error.UserError.class,
                () -> new ToolInvocationLedger().restoreCompletedFromJson(duplicated,
                        java.util.Set.of(SCOUT)));
        assertEquals("RunState contains invalid completed tool invocation ownership for the current agent graph.",
                repeatedAgent.getMessage());
    }
}
