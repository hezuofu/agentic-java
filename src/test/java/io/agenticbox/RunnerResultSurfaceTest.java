package io.agenticbox;

import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.of;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The result surface: a completed run reports the input it was given, the history it would feed the
 * next turn with, and every model response it saw. An interrupted run reports the same view of what
 * it produced so far.
 */
class RunnerResultSurfaceTest {
    private static final Model.ToolSpec MEASURE =
            new Model.ToolSpec("measure", "Measure", Agent.objectSchema());

    @Test
    void aCompletedRunReportsItsInputHistoryAndResponses() {
        var tool = new Agent.Tool(MEASURE, (ctx, args) -> json(6));
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer").action(tool).model(request -> {
            if (turns.getAndIncrement() == 0) {
                return of(call("call_1", "measure", json(Map.of())));
            }
            return new Model.Response(List.of(Model.Item.assistant(json("six"))),
                    new Model.Usage(1, 1, 1), "resp_2", "req_2", null, null);
        }).build();

        var result = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "Count"));

        assertEquals(1, result.input().size(), "the caller's single item");
        assertEquals("Count", result.input().get(0).data().asText());
        assertEquals(2, result.rawResponses().size(), "one response per model turn");
        assertEquals("resp_2", result.lastResponseId());

        var history = result.history();
        assertTrue(history.size() >= result.input().size() + 1, "history carries the answer too");
        assertEquals(result.input().get(0), history.get(0), "history opens with the caller's input");
        assertEquals("six", history.get(history.size() - 1).data().asText(),
                "history ends with what the run answered");
    }

    @Test
    void anInterruptedRunReportsItsInputAndOutputSoFar() {
        var tool = new Agent.Tool(MEASURE, (ctx, args) -> json(6),
                (ctx, args) -> true, null, null, null);
        var agent = Agent.builder("writer").action(tool)
                .model(request -> of(call("call_1", "measure", json(Map.of())))).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("cfg", new CheckpointStore.Memory()))
                .build());

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "Count"));

        assertEquals(1, paused.input().size());
        assertEquals("Count", paused.input().get(0).data().asText());
        assertEquals(2, paused.newItems().size(), "the caller's item plus the call it waits on");
        assertEquals(Model.Kind.TOOL_CALL, paused.newItems().get(1).kind());
        assertEquals(List.of(), paused.output(),
                "an unanswered call is an orphan for output shaping, as the reference drops it");
        assertEquals(List.of(paused.input().get(0)), paused.history(),
                "history keeps only what can be sent again");
    }

    @Test
    void aResponseWithoutAnIdReportsNoResponseId() {
        var agent = Agent.builder("writer").model(request -> text("ok")).build();

        var result = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "hi"));

        assertEquals(1, result.rawResponses().size());
        assertNull(result.lastResponseId(), "a response without an id reports none");
    }
}
