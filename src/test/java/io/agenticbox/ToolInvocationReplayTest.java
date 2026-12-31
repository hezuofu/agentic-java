package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.ModelBehaviorException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins the run-level effect of {@link io.agenticbox.state.ToolInvocationLedger}: a call id that already
 * committed in this run is replayed instead of executed twice, and reusing it for a different body
 * fails before the handler is reached.
 */
class ToolInvocationReplayTest {

    private static final Model.ToolSpec REVIEW =
            new Model.ToolSpec("review", "review", Agent.objectSchema());

    private static Agent agent(AtomicInteger executions, java.util.function.IntFunction<Model.Response> script) {
        var modelCalls = new AtomicInteger();
        return Agent.builder("writer")
                .action(new Agent.Tool(REVIEW, (context, arguments) -> {
                    executions.incrementAndGet();
                    return Agent.json("approved");
                }))
                .model(request -> script.apply(modelCalls.incrementAndGet()))
                .build();
    }

    @Test
    void theSameInvocationRepeatedInALaterTurnIsReplayedNotExecuted() {
        var executions = new AtomicInteger();
        var agent = agent(executions, turn -> switch (turn) {
            case 1, 2 -> Model.Response.of(call("same-call", "review",
                    Agent.json(Map.of("value", 1))));
            default -> Model.Response.text("done");
        });

        var result = new Runner(List.of(agent), null, null,
                new Runner.Retry(1, error -> false), null, null).run("writer", "start");

        assertInstanceOf(Runner.Completed.class, result);
        assertEquals(1, executions.get(),
                "the second turn repeats the identical invocation, so its effect must not run again");
    }

    @Test
    void reusingACommittedCallIdForADifferentInvocationFailsBeforeTheHandler() {
        var executions = new AtomicInteger();
        var agent = agent(executions, turn -> switch (turn) {
            case 1 -> Model.Response.of(call("same-call", "review", Agent.json(Map.of("value", 1))));
            case 2 -> Model.Response.of(call("same-call", "review", Agent.json(Map.of("value", 2))));
            default -> Model.Response.text("done");
        });

        var failure = assertThrows(ModelBehaviorException.class,
                () -> new Runner(List.of(agent), null, null,
                        new Runner.Retry(1, error -> false), null, null).run("writer", "start"));

        assertTrue(failure.getMessage()
                        .contains("was reused for a different invocation after its output was committed."),
                failure.getMessage());
        assertEquals(1, executions.get(), "the changed invocation never reaches the handler");
    }

    @Test
    void aDistinctCallIdStillExecutesOnItsOwn() {
        var executions = new AtomicInteger();
        var agent = agent(executions, turn -> switch (turn) {
            case 1 -> Model.Response.of(call("call-1", "review", Agent.json(Map.of("value", 1))));
            case 2 -> Model.Response.of(call("call-2", "review", Agent.json(Map.of("value", 2))));
            default -> Model.Response.text("done");
        });

        new Runner(List.of(agent), null, null, new Runner.Retry(1, error -> false), null, null)
                .run("writer", "start");

        assertEquals(2, executions.get(), "two call ids are two invocations");
    }
}
