package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.agenticbox.state.RunState;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins the frame's model response across an approval pause: the checkpoint records the response
 * that produced the pending calls, and the resumed run carries it forward into the next pause
 * instead of losing it, matching the reference's persisted frames.
 */
class RunnerResumeResponseTest {

    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();

        @Override public void save(String token, String command) { entries.put(token, command); }

        @Override public String take(String token) { return entries.remove(token); }

        String payload(Runner.Paused paused) { return entries.get(paused.checkpoint()); }
    }

    @Test
    void thePendingCallsCarryTheResponseThatProducedThemThroughEveryPause() {
        var turns = new AtomicInteger();
        var tool = new Agent.Tool(new Model.ToolSpec("publish", "publish", Agent.objectSchema()),
                (ctx, args) -> json("published"), (ctx, args) -> true, null, null, null);
        var agent = Agent.builder("writer").action(tool).model(request -> {
            if (turns.getAndIncrement() == 0) {
                // One turn, two approvals: each pause checkpoints the same model response.
                return new Model.Response(
                        List.of(Model.Response.call("c1", "publish", json(Map.of())),
                                Model.Response.call("c2", "publish", json(Map.of()))),
                        new Model.Usage(1, 9, 3), "resp-turn-1", "req-turn-1", null, null);
            }
            return Model.Response.text("done");
        }).build();
        var store = new Store();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("resume-response", store))
                .build());

        var first = assertInstanceOf(Runner.Paused.class, runner.run("writer", "go"));
        Model.Response firstSaved = RunState.fromJson(store.payload(first)).frames().get(0).lastResponse();
        assertNotNull(firstSaved, "the pause records the response behind the pending calls");
        assertEquals("resp-turn-1", firstSaved.responseId());
        assertEquals(2, firstSaved.items().size());

        var second = assertInstanceOf(Runner.Paused.class,
                runner.resume(first.checkpoint(), true));
        assertEquals("c2", second.call().id(), "the second approval is the paused one");
        Model.Response carried = RunState.fromJson(store.payload(second)).frames().get(0).lastResponse();
        assertNotNull(carried, "the resumed run keeps the restored response in its next checkpoint");
        assertEquals("resp-turn-1", carried.responseId());

        assertInstanceOf(Runner.Completed.class, runner.resume(second.checkpoint(), true));
        assertEquals(2, turns.get(), "the model was asked once more after the approvals settled");
    }
}
