package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.error.ToolTimeoutException;
import io.agenticbox.error.UserError;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class RunnerToolOptionsTest {
    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("work", "work", Agent.objectSchema());
    private static final JsonNode OUTPUT_SCHEMA = Agent.json(Map.of(
            "type", "object",
            "required", List.of("message"),
            "properties", Map.of("message", Map.of("type", "string")),
            "additionalProperties", false));

    private static Agent.Tool tool(Agent.Handler handler, JsonNode outputSchema,
                                   Agent.ToolOptions options) {
        return new Agent.Tool(SPEC, handler, null, null, null, outputSchema, options);
    }

    private static Runner runnerWith(Agent.Tool tool, AtomicReference<Model.Request> secondRequest) {
        var calls = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(tool)
                .model(request -> {
                    if (calls.getAndIncrement() == 0) {
                        return Model.Response.of(call("c1", "work", Agent.objectSchema()));
                    }
                    secondRequest.set(request);
                    return text("done");
                })
                .build();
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
    void disabledToolIsOmittedFromModelRequest() {
        var modelTools = new AtomicReference<List<Model.ToolSpec>>();
        var agent = Agent.builder("writer")
                .action(tool((context, input) -> Agent.json("called"), null,
                        Agent.ToolOptions.builder().enabled(context -> false).build()))
                .model(request -> {
                    modelTools.set(request.tools());
                    return text("done");
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals("done", completed.finalOutput().asText());
        assertTrue(modelTools.get().isEmpty());
    }

    @Test
    void unstructuredExecutionFailureUsesFixedModelVisibleFallback() {
        var secondRequest = new AtomicReference<Model.Request>();
        var runner = runnerWith(tool((context, input) -> {
            throw new IOException("sensitive provider detail");
        }, null, Agent.ToolOptions.DEFAULT), secondRequest);

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals("An error occurred while running the tool.",
                onlyToolResult(secondRequest.get()).asText());
    }

    @Test
    void customErrorFunctionReceivesArgumentsAndOriginalFailure() {
        var secondRequest = new AtomicReference<Model.Request>();
        var observed = new AtomicReference<Exception>();
        var arguments = new AtomicReference<JsonNode>();
        var failure = new IOException("sensitive");
        var options = Agent.ToolOptions.builder()
                .errorFunction((context, input, error) -> {
                    arguments.set(input);
                    observed.set(error);
                    return Agent.json("safe recovery");
                })
                .build();
        var runner = runnerWith(tool((context, input) -> { throw failure; }, null, options),
                secondRequest);

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertSame(failure, observed.get());
        assertNotNull(arguments.get());
        assertEquals("safe recovery", onlyToolResult(secondRequest.get()).asText());
    }

    @Test
    void explicitRaiseOnErrorFailsTheRun() {
        var options = Agent.ToolOptions.builder().raiseOnError().build();
        var runner = runnerWith(tool((context, input) -> {
            throw new IOException("sensitive");
        }, null, options), new AtomicReference<>());

        var failure = assertThrows(RunException.class, () -> runner.run("writer", "start"));

        assertEquals(RunException.Kind.TOOL, failure.kind());
        assertInstanceOf(IOException.class, failure.getCause());
    }

    @Test
    void structuredToolDefaultsToRaisingExecutionErrors() {
        var runner = runnerWith(tool((context, input) -> {
            throw new IOException("sensitive");
        }, OUTPUT_SCHEMA, Agent.ToolOptions.DEFAULT), new AtomicReference<>());

        var failure = assertThrows(RunException.class, () -> runner.run("writer", "start"));

        assertEquals(RunException.Kind.TOOL, failure.kind());
        assertInstanceOf(IOException.class, failure.getCause());
    }

    @Test
    void structuredOutputFailureCanBeRecoveredByErrorFunction() {
        var secondRequest = new AtomicReference<Model.Request>();
        var options = Agent.ToolOptions.builder()
                .errorFunction((context, input, error) -> {
                    assertInstanceOf(RunException.class, error);
                    return Agent.json(Map.of("message", "recovered"));
                })
                .build();
        var runner = runnerWith(tool((context, input) -> Agent.json("not an object"),
                OUTPUT_SCHEMA, options), secondRequest);

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals("recovered", onlyToolResult(secondRequest.get()).get("message").asText());
    }

    @Test
    void timeoutDefaultsToModelVisibleMessageForUnstructuredTools() {
        var secondRequest = new AtomicReference<Model.Request>();
        var options = Agent.ToolOptions.builder().timeoutMs(30L).build();
        var runner = runnerWith(tool((context, input) -> {
            Thread.sleep(5_000);
            return Agent.json("late");
        }, null, options), secondRequest);

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals("Tool 'work' timed out after 30ms.",
                onlyToolResult(secondRequest.get()).asText());
        assertFalse(Thread.currentThread().isInterrupted());
    }

    @Test
    void timeoutRaiseExceptionUsesToolTimeoutMetadata() {
        var options = Agent.ToolOptions.builder()
                .timeoutMs(30L)
                .timeoutBehavior(Agent.ToolTimeoutBehavior.RAISE_EXCEPTION)
                .build();
        var runner = runnerWith(tool((context, input) -> {
            Thread.sleep(5_000);
            return Agent.json("late");
        }, null, options), new AtomicReference<>());

        var failure = assertThrows(ToolTimeoutException.class,
                () -> runner.run("writer", "start"));

        assertEquals("work", failure.toolName());
        assertEquals(30, failure.timeoutMs());
        assertFalse(Thread.currentThread().isInterrupted());
    }

    @Test
    void structuredTimeoutFallbackMustBeExplicitAndProducesValidOutput() {
        assertThrows(UserError.class, () -> tool((context, input) -> Agent.json(Map.of()),
                OUTPUT_SCHEMA, Agent.ToolOptions.builder()
                        .timeoutBehavior(Agent.ToolTimeoutBehavior.ERROR_AS_RESULT)
                        .build()));

        var secondRequest = new AtomicReference<Model.Request>();
        var options = Agent.ToolOptions.builder()
                .timeoutMs(30L)
                .timeoutBehavior(Agent.ToolTimeoutBehavior.ERROR_AS_RESULT)
                .timeoutErrorFunction((context, error) -> Agent.json(Map.of("message", "timed out")))
                .build();
        var runner = runnerWith(tool((context, input) -> {
            Thread.sleep(5_000);
            return Agent.json(Map.of("message", "late"));
        }, OUTPUT_SCHEMA, options), secondRequest);

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals("timed out", onlyToolResult(secondRequest.get()).get("message").asText());
    }
}
