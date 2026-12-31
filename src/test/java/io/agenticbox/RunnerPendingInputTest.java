package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Input staged on a parked checkpoint is admitted before the next resumed model call. */
class RunnerPendingInputTest {
    private static final List<Model.Item> INPUT = List.of(Model.Item.user("start"));
    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("work", "work", Agent.objectSchema());

    private static Agent.Tool approvalTool() {
        return new Agent.Tool(SPEC, (context, input) -> Agent.json("tool output"),
                (context, input) -> true, null, null, null, null);
    }

    private static Agent agent(Agent.Tool tool, boolean stopsOnFirstTool,
                               AtomicReference<Model.Request> secondRequest) {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        return Agent.builder("writer").action(tool).toolUse(stopsOnFirstTool ? Agent.ToolUse.FIRST_RESULT_AS_FINAL : Agent.ToolUse.CONTINUE)
                .model(request -> {
                    if (calls.getAndIncrement() == 0) {
                        return Model.Response.of(Model.Response.call("c1", "work", Agent.json(Map.of())));
                    }
                    secondRequest.set(request);
                    return Model.Response.text("done");
                }).build();
    }

    @Test
    void stagedInputReachesTheNextResumedModelCall() {
        var secondRequest = new AtomicReference<Model.Request>();
        var runner = new Runner(List.of(agent(approvalTool(), false, secondRequest)));

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        var completed = assertInstanceOf(Runner.Completed.class, runner.resume(paused.checkpoint(),
                Runner.ApprovalDecision.once(true), List.of(Model.Item.user("one more thing"))));

        var kinds = secondRequest.get().history().stream().map(Model.Item::kind).toList();
        assertTrue(kinds.contains(Model.Kind.USER), "the staged message reached the model");
        var staged = secondRequest.get().history().stream()
                .filter(item -> item.kind() == Model.Kind.USER)
                .reduce((first, second) -> second)
                .orElseThrow();
        assertEquals("one more thing", staged.data().asText());
        assertEquals(2, completed.newItems().stream()
                .filter(item -> item.kind() == Model.Kind.USER).count(),
                "the staged input joins the run items exactly once");
    }

    @Test
    void anInterruptionThatMayEndTheRunRefusesStagedInput() {
        var runner = new Runner(List.of(agent(approvalTool(), true, new AtomicReference<>())));
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        var failure = assertThrows(UserError.class, () -> runner.resume(paused.checkpoint(),
                Runner.ApprovalDecision.once(true), List.of(Model.Item.user("late"))));

        assertEquals("Cannot add input to an interrupted RunState whose tool result may end the run",
                failure.getMessage());
    }

    @Test
    void anExhaustedTurnBudgetRefusesStagedInput() {
        var runner = new Runner(List.of(agent(approvalTool(), false, new AtomicReference<>())));
        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", INPUT, new Runner.Options(1, null, null, null)));

        var failure = assertThrows(UserError.class, () -> runner.resume(paused.checkpoint(),
                Runner.ApprovalDecision.once(true), List.of(Model.Item.user("late"))));

        assertEquals("Cannot add input to a RunState with no remaining model turns", failure.getMessage());
    }

    @Test
    void anAmbiguousConversationOwnerRefusesStagedInput() {
        var runner = new Runner(List.of(agent(approvalTool(), false, new AtomicReference<>())));
        var options = new Runner.Options(10, null, null, null, null, "resp-1", "conv-1");
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", INPUT, options));

        var failure = assertThrows(UserError.class, () -> runner.resume(paused.checkpoint(),
                Runner.ApprovalDecision.once(true), List.of(Model.Item.user("late"))));

        assertEquals("Pending RunState input requires exactly one server-managed conversation owner",
                failure.getMessage());
    }

    @Test
    void resumingWithoutStagedInputIsUnchanged() {
        var secondRequest = new AtomicReference<Model.Request>();
        var runner = new Runner(List.of(agent(approvalTool(), false, secondRequest)));
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        assertInstanceOf(Runner.Completed.class, runner.resume(paused.checkpoint(), true));
        assertEquals(1, secondRequest.get().history().stream()
                .filter(item -> item.kind() == Model.Kind.USER).count(),
                "only the original input, no phantom staged item");
    }
}
