package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The tool-use tracker travels with a checkpoint: a resumed run must still know which tools it used,
 * or it would send a stale {@code tool_choice} to the next model call.
 */
class RunnerToolUseTrackerCheckpointTest {
    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();
        @Override public void save(String token, String json) { entries.put(token, json); }
        @Override public String take(String token) { return entries.remove(token); }
        String only() { return entries.values().iterator().next(); }
    }

    /** Publishes without approval; confirming always asks the human first. */
    private static Agent twoCallAgent(AtomicInteger turn, List<Model.Request> requests) {
        var publish = new Agent.Tool(new Model.ToolSpec("publish", "publish", Agent.objectSchema()),
                (ctx, args) -> json("published"));
        var confirm = new Agent.Tool(new Model.ToolSpec("confirm", "confirm", Agent.objectSchema()),
                (ctx, args) -> json("confirmed"), (ctx, args) -> true, null, null, null);
        return Agent.builder("writer").action(publish).action(confirm)
                .settings(json(Map.of("toolChoice", "required")))
                .model(request -> {
                    requests.add(request);
                    if (turn.getAndIncrement() == 0) {
                        return new Model.Response(List.of(
                                Model.Response.call("c1", "publish", json(Map.of())),
                                Model.Response.call("c2", "confirm", json(Map.of()))),
                                new Model.Usage(1, 1, 1), "resp", "req", null, null);
                    }
                    return Model.Response.text("done");
                }).build();
    }

    private static Runner durable(Agent agent, Store store) {
        return new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("cfg", store))
                .build());
    }

    @Test
    void aResumedRunStillDropsTheStaleToolChoice() {
        var requests = new ArrayList<Model.Request>();
        var store = new Store();
        var runner = durable(twoCallAgent(new AtomicInteger(), requests), store);

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        assertInstanceOf(Runner.Completed.class, runner.resume(paused.checkpoint(), true, null, null, null));

        assertEquals("required", requests.get(0).settings().path("toolChoice").asText(),
                "nothing has been used yet on the first call");
        assertFalse(requests.get(1).settings().has("toolChoice"),
                "the resumed call knows the tool was already used");
    }

    @Test
    void theCheckpointRecordsUsedToolsUnderTheAgentName() {
        var store = new Store();
        var runner = durable(twoCallAgent(new AtomicInteger(), new ArrayList<>()), store);

        assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        var json = store.only();
        assertTrue(json.contains("\"toolUseTracker\""), "the tracker travels with the checkpoint");
        // The reference records every resolved function call, including the one still parked on
        // approval, so the resumed run knows a tool is already in play.
        assertTrue(json.contains("\"writer\":[\"publish\",\"confirm\"]"),
                "resolved calls are recorded under the agent name: " + json);
    }

    @Test
    void anUnknownAgentEntryIsRejected() {
        var store = new Store();
        var runner = durable(twoCallAgent(new AtomicInteger(), new ArrayList<>()), store);
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        store.save(paused.checkpoint(), store.only().replace("\"writer\":[\"publish\",\"confirm\"]",
                "\"ghost\":[\"publish\"]"));

        var failure = assertThrows(UserError.class,
                () -> runner.resume(paused.checkpoint(), true, null, null, null));
        assertEquals("Agent ghost not found", failure.getMessage());
    }
}
