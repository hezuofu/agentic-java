package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.error.ToolInputGuardrailTripwireTriggered;
import io.agenticbox.error.ToolOutputGuardrailTripwireTriggered;
import io.agenticbox.tool.ToolGuardrails;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class RunnerToolGuardrailsTest {
    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("work", "work", Agent.objectSchema());

    private static Agent.Tool tool(AtomicInteger invocations, Agent.ToolOptions options) {
        return new Agent.Tool(SPEC, (context, input) -> {
            invocations.incrementAndGet();
            return Agent.json("tool output");
        }, null, null, null, null, options);
    }

    private static Runner runnerWith(Agent.Tool tool, AtomicReference<Model.Request> secondRequest) {
        var calls = new AtomicInteger();
        var agent = Agent.builder("writer").action(tool).model(request -> {
            if (calls.getAndIncrement() == 0) {
                return Model.Response.of(call("c1", "work", Agent.json(java.util.Map.of())));
            }
            secondRequest.set(request);
            return text("done");
        }).build();
        return new Runner(List.of(agent));
    }

    private static JsonNode onlyToolResult(Model.Request request) {
        return request.history().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT)
                .reduce((first, second) -> second)
                .orElseThrow()
                .data();
    }

    @Test
    void allowRunsInputThenOutputAndRetainsMetadata() {
        var invocations = new AtomicInteger();
        var seenInputCall = new AtomicReference<Model.Item>();
        var seenOutput = new AtomicReference<JsonNode>();
        var options = Agent.ToolOptions.builder()
                .inputGuardrail(ToolGuardrails.defineInput("input-check", data -> {
                    seenInputCall.set(data.toolCall());
                    assertEquals("writer", data.agent().name());
                    return ToolGuardrails.allow(Agent.json("input info"));
                }))
                .outputGuardrail(ToolGuardrails.defineOutput("output-check", data -> {
                    seenOutput.set(data.output());
                    return ToolGuardrails.allow();
                }))
                .build();
        var secondRequest = new AtomicReference<Model.Request>();
        var completed = assertInstanceOf(Runner.Completed.class,
                runnerWith(tool(invocations, options), secondRequest)
                        .run("writer", "start"));

        assertEquals(1, invocations.get());
        assertEquals("c1", seenInputCall.get().id());
        assertEquals("tool output", seenOutput.get().asText());
        assertEquals("tool output", onlyToolResult(secondRequest.get()).asText());
        assertEquals(1, completed.toolInputGuardrailResults().size());
        assertEquals("input-check", completed.toolInputGuardrailResults().get(0).guardrail().name());
        assertEquals("tool_input", completed.toolInputGuardrailResults().get(0).guardrail().type());
        assertEquals("allow", completed.toolInputGuardrailResults().get(0).output().behavior().type().name()
                .toLowerCase());
        assertEquals(1, completed.toolOutputGuardrailResults().size());
        assertEquals("output-check", completed.toolOutputGuardrailResults().get(0).guardrail().name());
        assertEquals("tool_output", completed.toolOutputGuardrailResults().get(0).guardrail().type());
    }

    @Test
    void inputRejectionSkipsInvocationAndUsesMessageAsToolResult() {
        var invocations = new AtomicInteger();
        var outputGuardCalls = new AtomicInteger();
        var options = Agent.ToolOptions.builder()
                .inputGuardrail(ToolGuardrails.defineInput("block",
                        data -> ToolGuardrails.rejectContent("blocked by policy")))
                .outputGuardrail(ToolGuardrails.defineOutput("must-not-run", data -> {
                    outputGuardCalls.incrementAndGet();
                    return ToolGuardrails.allow();
                }))
                .build();
        var secondRequest = new AtomicReference<Model.Request>();
        var completed = assertInstanceOf(Runner.Completed.class,
                runnerWith(tool(invocations, options), secondRequest).run("writer", "start"));

        assertEquals(0, invocations.get());
        assertEquals(0, outputGuardCalls.get());
        assertEquals("blocked by policy", onlyToolResult(secondRequest.get()).asText());
        assertEquals(1, completed.toolInputGuardrailResults().size());
        assertEquals(ToolGuardrails.BehaviorType.REJECT_CONTENT,
                completed.toolInputGuardrailResults().get(0).output().behavior().type());
        assertEquals("blocked by policy",
                completed.toolInputGuardrailResults().get(0).output().behavior().message());
        assertTrue(completed.toolOutputGuardrailResults().isEmpty());
    }

    @Test
    void inputTripwireThrowsTypedExceptionWithResult() {
        var invocations = new AtomicInteger();
        var options = Agent.ToolOptions.builder()
                .inputGuardrail(ToolGuardrails.defineInput("trip",
                        data -> ToolGuardrails.throwException(Agent.json("details"))))
                .build();

        var failure = assertThrows(ToolInputGuardrailTripwireTriggered.class,
                () -> runnerWith(tool(invocations, options), new AtomicReference<>())
                        .run("writer", "start"));

        assertEquals(0, invocations.get());
        assertEquals("trip", failure.result().guardrail().name());
        assertEquals("details", failure.result().output().outputInfo().asText());
    }

    @Test
    void outputRejectionReplacesOutputAndStopsLaterGuardrails() {
        var laterGuardCalls = new AtomicInteger();
        var options = Agent.ToolOptions.builder()
                .outputGuardrail(ToolGuardrails.defineOutput("replace",
                        data -> ToolGuardrails.rejectContent("safe replacement")))
                .outputGuardrail(ToolGuardrails.defineOutput("later", data -> {
                    laterGuardCalls.incrementAndGet();
                    return ToolGuardrails.allow();
                }))
                .build();
        var secondRequest = new AtomicReference<Model.Request>();
        var completed = assertInstanceOf(Runner.Completed.class,
                runnerWith(tool(new AtomicInteger(), options), secondRequest)
                        .run("writer", "start"));

        assertEquals(0, laterGuardCalls.get());
        assertEquals("safe replacement", onlyToolResult(secondRequest.get()).asText());
        assertEquals(1, completed.toolOutputGuardrailResults().size());
        assertEquals("replace", completed.toolOutputGuardrailResults().get(0).guardrail().name());
    }

    @Test
    void outputTripwireThrowsTypedExceptionWithResult() {
        var options = Agent.ToolOptions.builder()
                .outputGuardrail(ToolGuardrails.defineOutput("trip",
                        data -> ToolGuardrails.throwException()))
                .build();

        var failure = assertThrows(ToolOutputGuardrailTripwireTriggered.class,
                () -> runnerWith(tool(new AtomicInteger(), options), new AtomicReference<>())
                        .run("writer", "start"));

        assertEquals("trip", failure.result().guardrail().name());
        assertEquals(ToolGuardrails.BehaviorType.THROW_EXCEPTION,
                failure.result().output().behavior().type());
    }

    @Test
    void outputReplacementIsValidatedAgainstStructuredSchema() {
        var schema = Agent.json(java.util.Map.of(
                "type", "object",
                "properties", java.util.Map.of("message", java.util.Map.of("type", "string")),
                "required", List.of("message"),
                "additionalProperties", false));
        var options = Agent.ToolOptions.builder()
                .outputGuardrail(ToolGuardrails.defineOutput("replace",
                        data -> ToolGuardrails.rejectContent("not an object")))
                .build();
        var tool = new Agent.Tool(SPEC, (context, input) -> Agent.json(java.util.Map.of("message", "ok")),
                null, null, null, schema, options);
        var runner = runnerWith(tool, new AtomicReference<>());

        assertThrows(RunException.class, () -> runner.run("writer", "start"));
    }
}
