package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.runner.ToolExecutionConfig;
import io.agenticbox.runner.ToolNameCollisionPolicy;
import io.agenticbox.runner.ToolNotFoundBehavior;
import io.agenticbox.tool.ToolGuardrails;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Per-run options override the runner configuration, and fall back to it when unset. */
class RunnerPerRunOverridesTest {
    private static final List<Model.Item> INPUT = List.of(Model.Item.user("start"));
    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("work", "work", Agent.objectSchema());

    private static Agent.Tool plainTool() {
        return new Agent.Tool(SPEC, (context, input) -> Agent.json("tool output"),
                null, null, null, null, null);
    }

    /** A tool that demands approval and rejects every input. */
    private static Agent.Tool guardedTool(AtomicInteger checks) {
        var options = Agent.ToolOptions.builder()
                .inputGuardrail(ToolGuardrails.defineInput("check", data -> {
                    checks.incrementAndGet();
                    return ToolGuardrails.rejectContent("not allowed");
                }))
                .build();
        return new Agent.Tool(SPEC, (context, input) -> Agent.json("tool output"),
                (context, input) -> true, null, null, null, options);
    }

    /** Asks for a tool the agent does not have, then answers in text once the error comes back. */
    private static Agent missingToolAgent(AtomicReference<Model.Request> seen) {
        var turns = new AtomicInteger();
        return Agent.builder("writer").action(plainTool()).model(request -> {
            if (turns.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("c1", "ghost", Agent.json(Map.of())));
            }
            seen.set(request);
            return Model.Response.text("done");
        }).build();
    }

    private static Agent toolCallAgent(AtomicReference<Model.Request> seen) {
        var turns = new AtomicInteger();
        return Agent.builder("writer").action(plainTool()).model(request -> {
            if (turns.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("c1", "work", Agent.json(Map.of())));
            }
            seen.set(request);
            return Model.Response.text("done");
        }).build();
    }

    @Test
    void aRunLevelNotFoundBehaviorWinsOverTheConfig() {
        var seen = new AtomicReference<Model.Request>();
        var runner = new Runner(List.of(missingToolAgent(seen)));

        var completed = assertInstanceOf(Runner.Completed.class, runner.run("writer", INPUT,
                Runner.Options.defaults()
                        .toolNotFoundBehavior(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL)));

        assertEquals("done", ((com.fasterxml.jackson.databind.JsonNode) completed.finalOutput()).asText());
        assertEquals(1, seen.get().history().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).count());
    }

    @Test
    void withoutARunLevelOverrideTheConfigApplies() {
        var runner = new Runner(List.of(missingToolAgent(new AtomicReference<>())));

        assertThrows(ModelBehaviorException.class, () -> runner.run("writer", INPUT,
                Runner.Options.defaults()));
    }

    @Test
    void aRunLevelCollisionPolicyReachesTheRequest() {
        var seen = new AtomicReference<Model.Request>();
        var agent = Agent.builder("writer").action(plainTool()).model(request -> {
            seen.set(request);
            return Model.Response.text("done");
        }).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolNameCollisionPolicy(ToolNameCollisionPolicy.WARN)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", INPUT,
                Runner.Options.defaults().toolNameCollisionPolicy(ToolNameCollisionPolicy.ERROR)));

        assertEquals(ToolNameCollisionPolicy.ERROR, seen.get().toolNameCollisionPolicy());
    }

    @Test
    void aRunLevelGuardrailOrderWinsOverTheConfig() {
        var checks = new AtomicInteger();
        var seen = new AtomicReference<Model.Request>();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer").action(guardedTool(checks)).model(request -> turns.getAndIncrement() == 0
                ? Model.Response.of(Model.Response.call("c1", "work", Agent.json(Map.of())))
                : Model.Response.text("done")).build();
        var runner = new Runner(List.of(agent));
        var options = Runner.Options.defaults()
                .toolExecution(ToolExecutionConfig.DEFAULT.withPreApprovalInputGuardrails(true));

        // The guardrail rejects before the approval question would be asked, so the run finishes
        // instead of pausing even though this tool always demands approval.
        assertInstanceOf(Runner.Completed.class, runner.run("writer", INPUT, options));
        assertEquals(1, checks.get());
    }

    @Test
    void theConfigStillAppliesWhenTheRunSetsNoOverrides() {
        var seen = new AtomicReference<Model.Request>();
        var runner = new Runner(List.of(toolCallAgent(seen)), Runner.Config.builder()
                .toolNameCollisionPolicy(ToolNameCollisionPolicy.ERROR)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));
        assertEquals(ToolNameCollisionPolicy.ERROR, seen.get().toolNameCollisionPolicy());
    }
}
