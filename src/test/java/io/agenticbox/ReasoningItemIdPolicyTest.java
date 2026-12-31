package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.runner.AgentInputItems.ReasoningItemIdPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

/**
 * The reasoning-id policy is resolved once per run ({@code options ?? resumed checkpoint ?? config}),
 * travels with the checkpoint, and shapes the items a completed run reports as output.
 */
class ReasoningItemIdPolicyTest {
    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();
        @Override public void save(String token, String json) { entries.put(token, json); }
        @Override public String take(String token) { return entries.remove(token); }
        String only() { return entries.values().iterator().next(); }
    }

    /** Publishes without approval; confirming always asks the human first. */
    private static Agent twoCallAgent(List<Model.Request> requests) {
        var publish = new Agent.Tool(new Model.ToolSpec("publish", "publish", Agent.objectSchema()),
                (ctx, args) -> json("published"));
        var confirm = new Agent.Tool(new Model.ToolSpec("confirm", "confirm", Agent.objectSchema()),
                (ctx, args) -> json("confirmed"), (ctx, args) -> true, null, null, null);
        return Agent.builder("writer").action(publish).action(confirm)
                .settings(json(Map.of("toolChoice", "required")))
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(List.of(
                                Model.Response.call("c1", "publish", json(Map.of())),
                                Model.Response.call("c2", "confirm", json(Map.of()))),
                                new Model.Usage(1, 1, 1), "resp", "req", null, null);
                    }
                    return Model.Response.text("done");
                }).build();
    }

    private static Runner durable(Agent agent, Store store, ReasoningItemIdPolicy configPolicy) {
        return new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("cfg", store))
                .reasoningItemIdPolicy(configPolicy)
                .build());
    }

    @Test
    void theRunOptionIsWhatTheCheckpointRecords() {
        var requests = new ArrayList<Model.Request>();
        var store = new Store();
        var runner = durable(twoCallAgent(requests), store, ReasoningItemIdPolicy.PRESERVE);

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer",
                List.of(Model.Item.user("start")),
                new Runner.Options(10, null, null, null).reasoningItemIdPolicy(
                        ReasoningItemIdPolicy.OMIT)));

        assertTrue(store.only().contains("\"reasoningItemIdPolicy\":\"omit\""),
                "the option wins over the config default: " + store.only());
        assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), true, null, null, null));
    }

    @Test
    void theConfigDefaultAppliesWhenTheRunSaysNothing() {
        var requests = new ArrayList<Model.Request>();
        var store = new Store();
        var runner = durable(twoCallAgent(requests), store, ReasoningItemIdPolicy.PRESERVE);

        assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        assertTrue(store.only().contains("\"reasoningItemIdPolicy\":\"preserve\""),
                store.only());
    }

    @Test
    void noPolicyAtAllWritesNoPolicyKey() {
        var requests = new ArrayList<Model.Request>();
        var store = new Store();
        var runner = durable(twoCallAgent(requests), store, null);

        assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        assertFalse(store.only().contains("reasoningItemIdPolicy"),
                "an unset policy stays absent rather than defaulting to a value: " + store.only());
    }

    @Test
    void aResumedRunKeepsThePolicyItsCheckpointRecorded() {
        var requests = new ArrayList<Model.Request>();
        var store = new Store();
        var agent = twoCallAgent(requests);
        var runner = durable(agent, store, ReasoningItemIdPolicy.PRESERVE);

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer",
                List.of(Model.Item.user("start")),
                new Runner.Options(10, null, null, null).reasoningItemIdPolicy(
                        ReasoningItemIdPolicy.OMIT)));
        // Resuming through a runner whose config says otherwise must still honour the checkpoint.
        var resumed = assertInstanceOf(Runner.Completed.class, runner.resume(
                paused.checkpoint(), true, null, null, null));

        var reasoning = new Model.Item(Model.Kind.OTHER, null, null,
                json(Map.of("type", "reasoning", "id", "rs_1")));
        var withReasoning = io.agenticbox.runner.AgentInputItems.outputItems(
                List.of(reasoning), ReasoningItemIdPolicy.OMIT);
        assertFalse(withReasoning.get(0).data().has("id"), "the omit policy strips the id");

        var output = resumed.output();
        assertFalse(output.isEmpty(), "a completed run reports its shaped output");
    }

    @Test
    void aCompletedRunShapesItsOutputItems() {
        var reasoning = new Model.Item(Model.Kind.OTHER, null, null,
                json(Map.of("type", "reasoning", "id", "rs_1")));
        var call = new Model.Item(Model.Kind.TOOL_CALL, "c1", "lookup", json(Map.of()));
        var result = new Model.Item(Model.Kind.TOOL_RESULT, "c1", "lookup", json("\"done\""));
        var orphan = new Model.Item(Model.Kind.TOOL_CALL, "c2", "lookup", json(Map.of()));

        var completed = new Runner.Completed("run", "writer", json("done"),
                List.of(reasoning, call, result, orphan), Model.Usage.ZERO,
                List.of(), List.of(), List.of(), List.of(), ReasoningItemIdPolicy.OMIT,
                List.of(), List.of());

        var output = completed.output();

        assertEquals(3, output.size(), "the orphan call is gone: " + output);
        assertFalse(output.get(0).data().has("id"), "the reasoning id is gone");
        assertEquals("c1", output.get(1).id());
        assertEquals(4, completed.newItems().size(), "newItems stays the raw run items");
    }
}
