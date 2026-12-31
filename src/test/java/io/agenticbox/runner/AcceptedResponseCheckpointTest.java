package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.state.RunState;
import io.agenticbox.state.RunStateSchema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * An accepted model response may only be replayed against the single server-side conversation that
 * owns it, and its terminal output may only be finalized once.
 */
class AcceptedResponseCheckpointTest {

    private static RunState state(String stepType, String conversationId, String previousResponseId) {
        return new RunState(RunStateSchema.CURRENT_SCHEMA_VERSION, RunStateSchema.JAVA_STATE_DIALECT,
                "config-1", "run-1", 10, 1, 0, stepType, "session-1", 0L,
                List.of(Model.Item.user("start")), null, List.of("c1"), Model.Usage.ZERO,
                List.of(), List.of(), List.of(), List.of(), Map.of(), Map.of(), List.of(),
                previousResponseId, conversationId).withAcceptedResponse(true);
    }

    @Test
    void anInterruptionCheckpointIsAcceptedOnlyWithOneOwner() {
        var conversationOwned = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, "conv-1", null);
        var responseOwned = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, null, "resp-1");
        var ambiguous = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, "conv-1", "resp-1");
        var ownerless = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, null, null);

        assertTrue(AcceptedResponseCheckpoint.isAcceptedResponseCheckpoint(conversationOwned));
        assertTrue(AcceptedResponseCheckpoint.isAcceptedResponseCheckpoint(responseOwned));
        // Two owners cannot both own the replay, and no owner cannot own it at all.
        var bothOwners = assertThrows(UserError.class,
                () -> AcceptedResponseCheckpoint.isAcceptedResponseCheckpoint(ambiguous));
        assertEquals(AcceptedResponseCheckpoint.OWNER_ERROR, bothOwners.getMessage());
        assertThrows(UserError.class,
                () -> AcceptedResponseCheckpoint.isAcceptedResponseCheckpoint(ownerless));
    }

    @Test
    void aCheckpointWithoutTheMarkerIsNotAccepted() {
        var parked = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, null, null)
                .withAcceptedResponse(false);

        assertFalse(AcceptedResponseCheckpoint.isAcceptedResponseCheckpoint(parked));
        // Nor does a run-again step carry acceptance, whatever its owner.
        assertFalse(AcceptedResponseCheckpoint.isAcceptedResponseCheckpoint(
                state(RunState.STEP_TYPE_NEXT_STEP_RUN_AGAIN, "conv-1", null)));
    }

    @Test
    void aResumeMayNotMoveAnAcceptedResponseToAnotherOwner() {
        var owned = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, "conv-1", null);

        AcceptedResponseCheckpoint.assertContinuationAuthority(owned, "conv-1", null);
        var moved = assertThrows(UserError.class, () -> AcceptedResponseCheckpoint
                .assertContinuationAuthority(owned, "conv-2", null));
        assertEquals(AcceptedResponseCheckpoint.CONTINUATION_OWNER_ERROR, moved.getMessage());
        assertThrows(UserError.class, () -> AcceptedResponseCheckpoint
                .assertContinuationAuthority(owned, null, "resp-9"));
    }

    @Test
    void processingStartsOnceAndKeepsItsOwner() {
        var owned = state(RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, "conv-1", null);

        var started = AcceptedResponseCheckpoint.markProcessingStarted(owned);

        assertEquals(Boolean.TRUE, started.acceptedResponseProcessingStarted());
        assertEquals(Boolean.TRUE, started.acceptedResponse());
        // A checkpoint without the marker is untouched.
        assertNull(AcceptedResponseCheckpoint
                .markProcessingStarted(state(RunState.STEP_TYPE_NEXT_STEP_RUN_AGAIN, "conv-1", null))
                .acceptedResponseProcessingStarted());
    }

    @Test
    void finalizationStartsOncePerAcceptedResponse() {
        var terminal = state(RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT, "conv-1", null);

        var started = AcceptedResponseCheckpoint.markFinalizationStarted(terminal);
        assertEquals(Boolean.TRUE, started.acceptedResponseFinalizationStarted());
        assertFalse(AcceptedResponseCheckpoint.hasUnfinishedLocalFinalization(terminal));

        var resumed = assertThrows(UserError.class, () -> AcceptedResponseCheckpoint
                .markFinalizationStarted(started));
        assertEquals(AcceptedResponseCheckpoint.UNFINISHED_FINALIZATION_ERROR, resumed.getMessage());
        // The checkpoint that recorded the started finalization is the one a resume must refuse.
        assertTrue(AcceptedResponseCheckpoint.hasUnfinishedLocalFinalization(started));
    }

    @Test
    void aTerminalStepWithoutAcceptanceIsNotGuarded() {
        var plain = state(RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT, "conv-1", null)
                .withAcceptedResponse(false);

        assertNull(AcceptedResponseCheckpoint.markFinalizationStarted(plain)
                .acceptedResponseFinalizationStarted());
        assertFalse(AcceptedResponseCheckpoint.hasUnfinishedLocalFinalization(plain));
    }
}
