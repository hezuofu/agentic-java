package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins deferred-tool continuation across a checkpoint: the checkpoint history carries the
 * {@code tool_search_output} that loaded the deferred tool (the evidence
 * {@link LoadedDeferredToolState} replays), so the resumed run may call that tool.
 */
class DeferredToolContinuationTest {

    private static Model.Item toolSearchOutput(String agent, String... toolNames) {
        var node = (ObjectNode) Agent.json(Map.of(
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
    void aResumedCheckpointThatLoadedADeferredToolCanCallIt() {
        var hiddenRuns = new AtomicInteger();
        var gateRuns = new AtomicInteger();
        var modelCalls = new AtomicInteger();
        var hidden = new Agent.Tool(
                Model.ToolSpec.builder("hidden", "deferred tool", Agent.objectSchema())
                        .deferLoading(true).build(),
                (context, arguments) -> {
                    hiddenRuns.incrementAndGet();
                    return Agent.json("hidden-result");
                });
        var gate = new Agent.Tool(
                new Model.ToolSpec("gate", "needs approval", Agent.objectSchema()),
                (context, arguments) -> {
                    gateRuns.incrementAndGet();
                    return Agent.json("gate-result");
                },
                (context, arguments) -> true, null, null, null);
        var agent = Agent.builder("writer")
                .action(hidden)
                .action(gate)
                .model(request -> {
                    int call = modelCalls.incrementAndGet();
                    if (call == 1) {
                        return new Model.Response(List.of(
                                Model.Response.call("g1", "gate", Agent.objectSchema())),
                                new Model.Usage(1, 0, 0));
                    }
                    if (call == 2) {
                        return new Model.Response(List.of(
                                Model.Response.call("h1", "hidden", Agent.objectSchema())),
                                new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        var runner = new Runner(List.of(agent));
        var input = new ArrayList<Model.Item>();
        input.add(Model.Item.user("start"));
        input.add(toolSearchOutput("writer", "hidden"));

        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", input, Runner.Options.defaults()));
        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), Runner.ApprovalDecision.once(true)));

        assertEquals(1, gateRuns.get());
        assertEquals(1, hiddenRuns.get(),
                "the resumed run must accept the deferred tool the checkpoint history loaded");
        assertEquals("done", completed.finalOutput().asText());
    }
}
