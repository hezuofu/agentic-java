package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.runner.ToolNotFoundBehavior;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins the deferred function-tool gate: a tool marked {@code deferLoading} may only run after a
 * {@code tool_search_output} in history loaded it, evaluated by
 * {@code LoadedDeferredToolState.collectFromHistory} and the runner's not-found behavior.
 */
class RunnerDeferredToolTest {

    private static Model.ToolSpec deferred(String name) {
        return Model.ToolSpec.builder(name, name, Agent.objectSchema()).deferLoading(true).build();
    }

    private static Model.Item toolSearchOutput(String agent, String... toolNames) {
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) Agent.json(Map.of(
                "type", "tool_search_output",
                "callId", "ts_1",
                "status", "completed",
                "toolSearchAgentName", agent));
        var tools = node.putArray("tools");
        for (String name : toolNames) {
            tools.addObject().put("type", "function").put("name", name);
        }
        return new Model.Item(Model.Kind.OTHER, null, null, node);
    }

    @Test
    void anUnloadedDeferredToolFailsTheRunByDefault() {
        var executed = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(deferred("hidden"), (ctx, args) -> {
                    executed.incrementAndGet();
                    return Agent.json("ok");
                }))
                .model(request -> new Model.Response(
                        List.of(call("c1", "hidden", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0)))
                .build();

        var failure = assertThrows(ModelBehaviorException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));

        assertTrue(failure.getMessage().contains("hidden")
                        && failure.getMessage().contains("before it was loaded via tool_search"),
                failure.getMessage());
        assertEquals(0, executed.get());
    }

    @Test
    void anUnloadedDeferredToolIsReportedToTheModelWhenErrorsAreReturned() {
        var executed = new AtomicInteger();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(deferred("hidden"), (ctx, args) -> {
                    executed.incrementAndGet();
                    return Agent.json("ok");
                }))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "hidden", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0))
                        : text("done"))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolNotFoundBehavior(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL)
                .build());

        var completed = assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));
        var result = completed.newItems().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).findFirst().orElseThrow();
        assertTrue(result.data().asText().contains("is not loaded for the current agent"),
                result.data().asText());
        assertEquals(0, executed.get());
    }

    @Test
    void aDeferredToolRunsOnceToolSearchOutputLoadedIt() {
        var executed = new AtomicInteger();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(deferred("hidden"), (ctx, args) -> {
                    executed.incrementAndGet();
                    return Agent.json("ok");
                }))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "hidden", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0))
                        : text("done"))
                .build();
        var session = new Session.Memory("s-1", List.of(toolSearchOutput("writer", "hidden")));

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(10, session, null, null)));

        assertEquals(1, executed.get(), "the loaded deferred tool executes");
        var result = completed.newItems().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).findFirst().orElseThrow();
        assertEquals("ok", result.data().asText());
    }

    @Test
    void aToolSearchOutputInTheSameResponseLoadsTheDeferredToolForThatResponse() {
        var executed = new AtomicInteger();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(deferred("hidden"), (ctx, args) -> {
                    executed.incrementAndGet();
                    return Agent.json("ok");
                }))
                .model(request -> {
                    if (turns.getAndIncrement() > 0) return text("done");
                    var search = Agent.json(Map.of(
                            "type", "tool_search_output", "callId", "ts_1", "status", "completed"));
                    var tool = search.get("tools");
                    // the response carries an unsolicited search result followed by the call it loads
                    var loaded = (com.fasterxml.jackson.databind.node.ObjectNode) search;
                    loaded.putArray("tools").addObject().put("type", "function").put("name", "hidden");
                    return new Model.Response(List.of(
                            new Model.Item(Model.Kind.ASSISTANT, null, null, loaded),
                            call("c1", "hidden", Agent.objectSchema())), new Model.Usage(1, 0, 0));
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(1, executed.get(), "the call is allowed because the same response loaded it");
        assertEquals("done", completed.finalOutput().asText());
    }

    @Test
    void aToolSearchOutputFromAnotherAgentDoesNotLoadTheTool() {
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(deferred("hidden"), (ctx, args) -> Agent.json("ok")))
                .model(request -> new Model.Response(List.of(call("c1", "hidden", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0)))
                .build();
        var session = new Session.Memory("s-1", List.of(toolSearchOutput("other", "hidden")));

        assertThrows(ModelBehaviorException.class, () -> new Runner(List.of(agent))
                .run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(10, session, null, null)));
    }
}
