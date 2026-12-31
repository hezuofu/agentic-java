package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.runner.ToolNotFoundBehavior;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** A call for a tool the agent does not have: fail the run, or answer it with a tool result. */
class RunnerToolNotFoundBehaviorTest {
    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("work", "work", Agent.objectSchema());

    private static Agent.Tool tool(AtomicInteger invocations) {
        return new Agent.Tool(SPEC, (context, input) -> {
            invocations.incrementAndGet();
            return Agent.json("tool output");
        }, null, null, null, null, null);
    }

    /** First turn asks for {@code ghost}, every later turn answers with text. */
    private static Agent agent(AtomicInteger turns, AtomicReference<Model.Request> secondRequest) {
        return Agent.builder("writer").action(tool(new AtomicInteger())).model(request -> {
            if (turns.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("c1", "ghost", Agent.json(Map.of())));
            }
            secondRequest.set(request);
            return Model.Response.text("done");
        }).build();
    }

    @Test
    void theDefaultRaiseErrorNamesTheToolAndTheAgent() {
        var runner = new Runner(List.of(agent(new AtomicInteger(), new AtomicReference<>())));

        var failure = assertThrows(ModelBehaviorException.class, () -> runner.run("writer", "start"));

        assertEquals("Tool ghost not found in agent writer.", failure.getMessage());
    }

    @Test
    void returnErrorToModelAnswersTheCallAndKeepsGoing() {
        var turns = new AtomicInteger();
        var secondRequest = new AtomicReference<Model.Request>();
        var runner = new Runner(List.of(agent(turns, secondRequest)), Runner.Config.builder()
                .toolNotFoundBehavior(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL)
                .build());

        var completed = assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals("done", ((com.fasterxml.jackson.databind.JsonNode) completed.finalOutput()).asText());
        var answers = secondRequest.get().history().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT)
                .toList();
        assertEquals(1, answers.size(), "one error result, no retry and no execution");
        assertEquals("Tool 'ghost' not found.", answers.get(0).data().asText());
        assertEquals("c1", answers.get(0).id());
    }

    @Test
    void aMissingToolIsNotSchemaValidated() {
        // The call carries arguments no tool schema would accept; only resolution matters here.
        var turns = new AtomicInteger();
        var secondRequest = new AtomicReference<Model.Request>();
        var agent = Agent.builder("writer").action(tool(new AtomicInteger())).model(request -> {
            if (turns.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("c1", "ghost",
                        Agent.json(Map.of("unexpected", List.of(1, 2, 3)))));
            }
            secondRequest.set(request);
            return Model.Response.text("done");
        }).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolNotFoundBehavior(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));
        assertTrue(secondRequest.get().history().stream()
                .anyMatch(item -> item.kind() == Model.Kind.TOOL_RESULT
                        && item.data().asText().equals("Tool 'ghost' not found.")));
    }

    @Test
    void aDisabledToolIsMissingRatherThanExecuted() {
        var invocations = new AtomicInteger();
        var turns = new AtomicInteger();
        var disabled = new Agent.Tool(SPEC, (context, input) -> {
            invocations.incrementAndGet();
            return Agent.json("tool output");
        }, null, null, null, null,
                Agent.ToolOptions.builder().enabled(context -> false).build());
        var agent = Agent.builder("writer").action(disabled).model(request -> turns.getAndIncrement() == 0
                ? Model.Response.of(Model.Response.call("c1", "work", Agent.json(Map.of())))
                : Model.Response.text("done")).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolNotFoundBehavior(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));
        assertEquals(0, invocations.get(), "an unavailable tool is never executed");
    }
}
