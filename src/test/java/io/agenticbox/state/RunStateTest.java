package io.agenticbox.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors the persisted RunState envelope: checkpoint payload for Runner.resume. */
class RunStateTest {

    private static RunState sample() {
        return new RunState(
            RunStateSchema.CURRENT_SCHEMA_VERSION,
            RunStateSchema.JAVA_STATE_DIALECT,
            "config-1",
            "run-1",
            10,
            2,
            1,
            RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION,
            "session-1",
            3L,
            List.of(Model.Item.user("hi")),
            new PendingSessionWrite.CompactionPending("session-1", 0, 1, null, null),
            List.of("call-1"),
            new Model.Usage(1, 10, 20),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            Map.of(),
            List.of(new RunState.Frame("writer", List.of(Model.Item.user("hi")),
                List.of(Model.Item.user("next")), 0)),
            "resp-1",
            "conv-1"
        );
    }

    @Test
    void jsonUsesThePersistedKeyNames() {
        String json = sample().toJson();
        assertTrue(json.contains("\"$schemaVersion\":\"1.28\""), json);
        assertTrue(json.contains("\"id\":\"run-1\""), json);
        assertTrue(json.contains("\"currentTurnPersistedItemCount\":1"), json);
        assertTrue(json.contains("\"currentStepType\":\"next_step_interruption\""), json);
        assertTrue(json.contains("\"frames\":["), json);
    }

    @Test
    void roundTripsThroughJsonAndRecords() {
        RunState original = sample();
        assertEquals(original, RunState.fromJson(original.toJson()));
        assertEquals(original, RunState.fromRecord(original.toRecord()));
        assertEquals(1, RunState.fromJson(original.toJson()).persistedItemCountOrZero());
    }

    @Test
    void acceptedResponseMarkersTravelOnlyWhenSet() {
        var plain = sample();
        assertFalse(plain.toJson().contains("acceptedResponse"), plain.toJson());

        var accepted = plain.withAcceptedResponse(true)
                .withAcceptedResponseProcessingStarted(true)
                .withAcceptedResponseFinalizationStarted(false);

        var restored = RunState.fromJson(accepted.toJson());
        assertEquals(Boolean.TRUE, restored.acceptedResponse());
        assertEquals(Boolean.TRUE, restored.acceptedResponseProcessingStarted());
        assertNull(restored.acceptedResponseFinalizationStarted());
        // Every other slot survives the copy.
        assertEquals(plain.stepType(), restored.stepType());
        assertEquals(plain.newItems(), restored.newItems());
        assertEquals(plain.callIds(), restored.callIds());
    }

    @Test
    void blockedSessionStartIndexOnlyTravelsWhenTheCheckpointHasABlockedSuffix() {
        var plain = sample();
        assertFalse(plain.toJson().contains("blockedSessionStartIndex"), plain.toJson());
        assertNull(RunState.fromJson(plain.toJson()).blockedSessionStartIndex());

        String withSuffix = plain.toJson().replaceFirst("\\{",
                "{\"blockedSessionStartIndex\":2,");
        var restored = RunState.fromJson(withSuffix);
        assertEquals(2, restored.blockedSessionStartIndex());
        // A later copy keeps the suffix start it inherited.
        assertEquals(2, restored.withAcceptedResponse(true).blockedSessionStartIndex());
        assertEquals(2, restored.withPersistedItemCount(1).blockedSessionStartIndex());
        assertTrue(restored.toJson().contains("\"blockedSessionStartIndex\":2"), restored.toJson());
    }

    @Test
    void unsupportedVersionsAndMissingDialectsAreRefused() {
        assertThrows(RuntimeException.class, () -> new RunState("0.9", "d", "c", "r", 1, 1, null,
            RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, null, 0L, List.of(), null, List.of(),
            Model.Usage.ZERO, List.of(), List.of(), List.of(), List.of(), Map.of(), Map.of(),
            List.of(), null, null));
        assertThrows(IllegalArgumentException.class, () -> new RunState(
            RunStateSchema.CURRENT_SCHEMA_VERSION, " ", "c", "r", 1, 1, null,
            RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION, null, 0L, List.of(), null, List.of(),
            Model.Usage.ZERO, List.of(), List.of(), List.of(), List.of(), Map.of(), Map.of(),
            List.of(), null, null));
    }
}
