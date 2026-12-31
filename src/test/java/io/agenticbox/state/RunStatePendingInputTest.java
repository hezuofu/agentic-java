package io.agenticbox.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Staged input travels with a checkpoint so a resumed run can still admit it. */
class RunStatePendingInputTest {
    private static RunState state(List<Model.Item> pendingInput) {
        return new RunState(
                RunStateSchema.CURRENT_SCHEMA_VERSION, RunStateSchema.JAVA_STATE_DIALECT,
                "cfg", "run-1", 10, 1, null, RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION,
                null, 0, List.of(Model.Item.user("hi")), null, List.of("call-1"),
                Model.Usage.ZERO, List.of(), List.of(), List.of(), List.of(), null, null,
                List.of(new RunState.Frame("writer", List.of(), List.of(), 0)), null, null,
                null, null, null, pendingInput, Map.of(), null, null);
    }

    @Test
    void pendingInputSurvivesTheJsonRoundTrip() {
        var original = state(List.of(Model.Item.user("staged")));

        var restored = RunState.fromJson(original.toJson());

        assertEquals(1, restored.pendingInput().size());
        assertEquals("staged", restored.pendingInput().get(0).data().asText());
        assertEquals(original, restored);
    }

    @Test
    void absentPendingInputReadsAsEmpty() {
        var restored = RunState.fromJson(state(List.of()).toJson());

        assertTrue(restored.pendingInput().isEmpty());
    }

    @Test
    void theWiththersPreservePendingInput() {
        var original = state(List.of(Model.Item.user("staged")));

        assertEquals(original.pendingInput(), original.withSandbox(java.util.Map.of()).pendingInput());
        assertTrue(original.withTracing(null, null).pendingInput().size() == 1);
    }
}
