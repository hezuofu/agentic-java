package io.agenticbox;

import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.runner.RunErrorHandlerResult;
import io.agenticbox.runner.RunErrorHandlers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * An exhausted turn budget is offered to the run's error handlers before it fails the run, which is
 * what {@code prepareRunErrorFinalOutput} does in the reference.
 */
class RunnerMaxTurnsErrorHandlerTest {
    private static final Model.ToolSpec SPIN =
            new Model.ToolSpec("spin", "Spin once", Agent.objectSchema());

    /** Spins forever, so a budget of one turn is always exhausted. */
    private static Agent looping(List<String> turns) {
        var tool = new Agent.Tool(SPIN, (ctx, args) -> json("spun"));
        return Agent.builder("writer").action(tool).model(request -> {
            turns.add("turn");
            return of(call("call_" + turns.size(), "spin", json(Map.of())));
        }).build();
    }

    private static Runner.Completed runHandled(Agent agent, RunErrorHandlers handlers, int maxTurns) {
        var runner = new Runner(List.of(agent), Runner.Config.builder().errorHandlers(handlers).build());
        return assertInstanceOf(Runner.Completed.class,
                runner.run("writer", List.of(Model.Item.user("write")),
                        new Runner.Options(maxTurns, null, null, null)));
    }

    private static RunException runFailed(Agent agent, RunErrorHandlers handlers, int maxTurns) {
        var runner = new Runner(List.of(agent), Runner.Config.builder().errorHandlers(handlers).build());
        return assertThrows(RunException.class, () -> runner.run("writer",
                List.of(Model.Item.user("write")), new Runner.Options(maxTurns, null, null, null)));
    }

    @Test
    void aBudgetHandlerAnswersForARunThatRanOutOfTurns() {
        var turns = new ArrayList<String>();
        var handledTurns = new ArrayList<Integer>();
        var handlers = RunErrorHandlers.builder()
                .maxTurns(input -> {
                    handledTurns.add(turns.size());
                    return RunErrorHandlerResult.of(json("Out of turns, here is what I have"));
                })
                .build();

        var result = runHandled(looping(turns), handlers, 1);

        assertEquals("Out of turns, here is what I have", result.finalOutput().asText());
        assertEquals(1, handledTurns.size(), "the handler ran once");
        assertEquals(1, turns.size(), "the budget allowed exactly one model turn");
    }

    @Test
    void theSnapshotTellsTheHandlerWhichBudgetWasSpent() {
        var turns = new ArrayList<String>();
        var seen = new ArrayList<Object>();
        var handlers = RunErrorHandlers.builder()
                .maxTurns(input -> {
                    seen.add(input.error());
                    seen.add(input.runData().lastAgent().name());
                    return RunErrorHandlerResult.of(json("done"));
                })
                .build();

        runHandled(looping(turns), handlers, 1);

        assertTrue(seen.get(0) instanceof RunException failure
                && failure.kind() == RunException.Kind.MAX_TURNS, "the failure is the budget");
        assertEquals("writer", seen.get(1));
    }

    @Test
    void aBudgetHandlerThatDeclinesStillFailsTheRun() {
        var turns = new ArrayList<String>();
        var handlers = RunErrorHandlers.builder().maxTurns(input -> null).build();

        var failure = runFailed(looping(turns), handlers, 1);

        assertEquals(RunException.Kind.MAX_TURNS, failure.kind());
    }

    @Test
    void aRunWithoutHandlersStillFailsOnItsBudget() {
        var turns = new ArrayList<String>();

        var failure = runFailed(looping(turns), null, 1);

        assertEquals(RunException.Kind.MAX_TURNS, failure.kind());
    }

    @Test
    void theFallbackAnswersWhenNoBudgetHandlerIsRegistered() {
        var turns = new ArrayList<String>();
        var trail = new ArrayList<String>();
        var handlers = RunErrorHandlers.builder()
                .invalidFinalOutput(input -> {
                    trail.add("invalidFinalOutput");
                    return RunErrorHandlerResult.of(json("wrong kind"));
                })
                .fallback(input -> {
                    trail.add("fallback");
                    return RunErrorHandlerResult.of(json("fallback answer"));
                })
                .build();

        var result = runHandled(looping(turns), handlers, 1);

        assertEquals(List.of("fallback"), trail,
                "a budget failure never reaches the invalid-final-output handler");
        assertEquals("fallback answer", result.finalOutput().asText());
    }
}
