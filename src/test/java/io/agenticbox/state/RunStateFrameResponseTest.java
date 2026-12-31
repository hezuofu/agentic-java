package io.agenticbox.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins the per-frame model response inside a checkpoint: the reference persists each frame's last
 * model response so a resumed turn keeps the response that produced the pending call (guardrail
 * details, response-id based compaction, streaming history).
 */
class RunStateFrameResponseTest {

    private static Model.Response response() {
        return new Model.Response(
                List.of(Model.Item.assistant(Agent.json("working")),
                        Model.Response.call("call-1", "publish", Agent.json(Map.of()))),
                new Model.Usage(1, 12, 4),
                "resp-1", "req-1", Agent.json(Map.of("provider", "mock")), null);
    }

    private static RunState state(RunState.Frame frame) {
        return new RunState(
            RunStateSchema.CURRENT_SCHEMA_VERSION,
            RunStateSchema.JAVA_STATE_DIALECT,
            "config-1",
            "run-1",
            10,
            1,
            0,
            RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION,
            null,
            0L,
            List.of(Model.Item.user("hi")),
            null,
            List.of("call-1"),
            new Model.Usage(1, 12, 4),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            Map.of(),
            List.of(frame),
            "resp-1",
            null);
    }

    @Test
    void aFrameKeepsItsLastModelResponseThroughJson() {
        var frame = new RunState.Frame("writer", List.of(Model.Item.user("hi")),
                List.of(Model.Response.call("call-1", "publish", Agent.json(Map.of()))), 0,
                response());
        var original = state(frame);

        assertEquals(original, RunState.fromJson(original.toJson()));

        Model.Response restored = RunState.fromJson(original.toJson()).frames().get(0).lastResponse();
        assertNotNull(restored);
        assertEquals("resp-1", restored.responseId());
        assertEquals("req-1", restored.requestId());
        assertEquals(12, restored.usage().inputTokens());
        assertEquals(2, restored.items().size());
        assertEquals("working", restored.items().get(0).data().asText());
        assertEquals("publish", restored.items().get(1).name());
        assertEquals("mock", restored.providerData().get("provider").asText());
    }

    @Test
    void aFrameWithoutAResponseStaysWithoutOne() {
        var frame = new RunState.Frame("writer", List.of(Model.Item.user("hi")), List.of(), 0);
        assertNull(RunState.fromJson(state(frame).toJson()).frames().get(0).lastResponse());
    }
}
