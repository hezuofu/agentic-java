package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.runner.ToolExecutionConfig;
import io.agenticbox.tool.ToolGuardrails;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins where a function tool's input guardrails sit relative to the approval interruption: right
 * before execution by default, and additionally before the approval request when the run opted in.
 */
class RunnerToolGuardrailOrderingTest {
    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("work", "work", Agent.objectSchema());

    private static Agent.Tool tool(AtomicInteger checks, AtomicInteger invocations, boolean needsApproval) {
        var options = Agent.ToolOptions.builder()
                .inputGuardrail(ToolGuardrails.defineInput("input-check", data -> {
                    checks.incrementAndGet();
                    return ToolGuardrails.rejectContent("not allowed");
                }))
                .build();
        return new Agent.Tool(SPEC, (context, input) -> {
            invocations.incrementAndGet();
            return Agent.json("tool output");
        }, needsApproval ? (context, input) -> true : null, null, null, null, options);
    }

    private static Agent agent(Agent.Tool tool) {
        var turns = new AtomicInteger();
        return Agent.builder("writer").action(tool).model(request -> turns.getAndIncrement() == 0
                ? Model.Response.of(Model.Response.call("c1", "work", Agent.json(Map.of())))
                : Model.Response.text("done")).build();
    }

    @Test
    void byDefaultTheGuardrailRunsOnlyAfterApproval() {
        var checks = new AtomicInteger();
        var invocations = new AtomicInteger();
        var runner = new Runner(List.of(agent(tool(checks, invocations, true))));

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        assertEquals(0, checks.get(), "the approval interrupt comes first, without a guardrail pass");

        var completed = assertInstanceOf(Runner.Completed.class, runner.resume(paused.checkpoint(), true));
        assertEquals(1, checks.get(), "the guardrail runs once, immediately before execution");
        assertEquals(0, invocations.get(), "a rejected call never reaches the tool");
        assertTrue(completed.newItems().stream().anyMatch(item -> item.kind() == Model.Kind.TOOL_RESULT),
                "the rejection is reported back as a tool result");
    }

    @Test
    void optingIntoPreApprovalGuardrailsRejectsBeforePausing() {
        var checks = new AtomicInteger();
        var invocations = new AtomicInteger();
        var runner = new Runner(List.of(agent(tool(checks, invocations, true))), Runner.Config.builder()
                .toolExecution(ToolExecutionConfig.DEFAULT.withPreApprovalInputGuardrails(true))
                .build());

        var result = runner.run("writer", "start");

        assertFalse(result instanceof Runner.Paused, "a rejection never asks for approval");
        assertInstanceOf(Runner.Completed.class, result);
        assertEquals(1, checks.get(), "the guardrail ran before the approval would have been requested");
        assertEquals(0, invocations.get());
    }

    @Test
    void optingIntoCoversTheApprovedExecutionToo() {
        var checks = new AtomicInteger();
        var invocations = new AtomicInteger();
        var allowOnce = new AtomicInteger();
        var options = Agent.ToolOptions.builder()
                .inputGuardrail(ToolGuardrails.defineInput("input-check", data -> {
                    checks.incrementAndGet();
                    return allowOnce.getAndIncrement() == 0
                            ? ToolGuardrails.allow()
                            : ToolGuardrails.rejectContent("not allowed");
                }))
                .build();
        var tool = new Agent.Tool(SPEC, (context, input) -> {
            invocations.incrementAndGet();
            return Agent.json("tool output");
        }, (context, input) -> true, null, null, null, options);
        var runner = new Runner(List.of(agent(tool)), Runner.Config.builder()
                .toolExecution(ToolExecutionConfig.DEFAULT.withPreApprovalInputGuardrails(true))
                .build());

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        assertEquals(1, checks.get(), "the pre-approval pass allowed the call through");
        runner.resume(paused.checkpoint(), true);
        assertEquals(2, checks.get(), "the same guardrails run again right before execution");
        assertEquals(0, invocations.get());
    }

    @Test
    void aToolThatNeedsNoApprovalIsCheckedOnceAtExecution() {
        var checks = new AtomicInteger();
        var invocations = new AtomicInteger();
        var runner = new Runner(List.of(agent(tool(checks, invocations, false))));

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals(1, checks.get(), "one pass, at execution time");
        assertEquals(0, invocations.get(), "the rejection stops the invocation");
    }
}
