package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.error.InputGuardrailTripwireTriggered;
import io.agenticbox.error.OutputGuardrailTripwireTriggered;
import io.agenticbox.guardrail.Guardrails;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RunnerAgentGuardrailsTest {
    private static final Model.ToolSpec REVIEW =
            new Model.ToolSpec("review", "review", Agent.objectSchema());

    @Test
    void inputAndOutputResultsAreExposed() {
        var agent = Agent.builder("writer")
                .inputGuardrail(Guardrails.defineInput("input", data -> {
                    assertEquals("writer", data.agent().name());
                    assertTrue(data.input().isArray());
                    return Guardrails.FunctionOutput.allow(Agent.json("checked"));
                }))
                .outputGuardrail(Guardrails.defineOutput("output", data -> {
                    assertEquals("done", data.agentOutput().asText());
                    assertNotNull(data.details());
                    return Guardrails.FunctionOutput.allow();
                }))
                .model(request -> text("done"))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals("input", completed.inputGuardrailResults().get(0).guardrail().name());
        assertEquals("input", completed.inputGuardrailResults().get(0).guardrail().type());
        assertFalse(completed.inputGuardrailResults().get(0).output().tripwireTriggered());
        assertEquals("output", completed.outputGuardrailResults().get(0).guardrail().name());
        assertEquals("output", completed.outputGuardrailResults().get(0).guardrail().type());
        assertEquals("writer", completed.outputGuardrailResults().get(0).agent());
    }

    @Test
    void inputTripwirePreventsModelCall() {
        var modelCalls = new AtomicInteger();
        var agent = Agent.builder("writer")
                .inputGuardrail(Guardrails.defineInput("block",
                        data -> Guardrails.FunctionOutput.tripwire(Agent.json("not allowed")), false))
                .model(request -> {
                    modelCalls.incrementAndGet();
                    return text("should not happen");
                })
                .build();

        var failure = assertThrows(InputGuardrailTripwireTriggered.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(0, modelCalls.get());
        assertEquals("block", failure.result().guardrail().name());
        assertEquals("not allowed", failure.result().output().outputInfo().asText());
    }

    @Test
    void parallelInputGuardrailRunsAlongsideModelCall() {
        var modelStarted = new java.util.concurrent.CountDownLatch(1);
        var agent = Agent.builder("writer")
                .inputGuardrail(Guardrails.defineInput("parallel", data -> {
                    assertTrue(modelStarted.await(5, java.util.concurrent.TimeUnit.SECONDS),
                            "model should start while the parallel input guardrail is running");
                    return Guardrails.FunctionOutput.allow();
                }))
                .model(request -> {
                    modelStarted.countDown();
                    return text("done");
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(1, completed.inputGuardrailResults().size());
    }

    @Test
    void runnerGuardrailsRunBeforeAgentGuardrails() {
        var agent = Agent.builder("writer")
                .inputGuardrail(Guardrails.defineInput("agent-input",
                        data -> Guardrails.FunctionOutput.allow()))
                .outputGuardrail(Guardrails.defineOutput("agent-output",
                        data -> Guardrails.FunctionOutput.allow()))
                .model(request -> text("done"))
                .build();
        var config = Runner.Config.builder()
                .inputGuardrail(Guardrails.defineInput("runner-input", data -> {
                    assertEquals("writer", data.agent().name());
                    return Guardrails.FunctionOutput.allow();
                }))
                .outputGuardrail(Guardrails.defineOutput("runner-output", data -> {
                    assertEquals("done", data.agentOutput().asText());
                    return Guardrails.FunctionOutput.allow();
                }))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent), config).run("writer", "start"));

        assertEquals(List.of("runner-input", "agent-input"),
                completed.inputGuardrailResults().stream()
                        .map(result -> result.guardrail().name()).toList());
        assertEquals(List.of("runner-output", "agent-output"),
                completed.outputGuardrailResults().stream()
                        .map(result -> result.guardrail().name()).toList());
    }

    @Test
    void outputTripwirePreventsSessionCommit() {
        var session = new Session.Memory();
        var agent = Agent.builder("writer")
                .outputGuardrail(Guardrails.defineOutput("block",
                        data -> Guardrails.FunctionOutput.tripwire()))
                .model(request -> text("candidate"))
                .build();

        assertThrows(OutputGuardrailTripwireTriggered.class,
                () -> new Runner(List.of(agent)).run("writer",
                        List.of(Model.Item.user("start")),
                        new Runner.Options(5, session, null, null)));

        assertTrue(session.snapshot().items().isEmpty());
    }

    @Test
    void guardrailResultsSurviveDurableApprovalCheckpoint() {
        var modelCalls = new AtomicInteger();
        var agent = Agent.builder("writer")
                .inputGuardrail(Guardrails.defineInput("input",
                        data -> Guardrails.FunctionOutput.allow()))
                .outputGuardrail(Guardrails.defineOutput("output",
                        data -> Guardrails.FunctionOutput.allow()))
                .action(new Agent.Tool(REVIEW,
                        (context, arguments) -> Agent.json("ok"),
                        (context, arguments) -> true, null, null, null))
                .model(request -> modelCalls.incrementAndGet() == 1
                        ? Model.Response.of(call("c1", "review", Agent.objectSchema()))
                        : text("done"))
                .build();
        var durable = new Runner.DurableApprovals("guardrail-checkpoint", new CheckpointStore.Memory());
        var firstRunner = new Runner(List.of(agent), null, null,
                new Runner.Retry(1, error -> false), null, durable);

        var paused = assertInstanceOf(Runner.Paused.class, firstRunner.run("writer", "start"));
        assertEquals(1, paused.inputGuardrailResults().size());

        var secondRunner = new Runner(List.of(agent), null, null,
                new Runner.Retry(1, error -> false), null, durable);
        var completed = assertInstanceOf(Runner.Completed.class,
                secondRunner.resume(paused.checkpoint(), true, null, null, null));

        assertEquals(1, completed.inputGuardrailResults().size());
        assertEquals("input", completed.inputGuardrailResults().get(0).guardrail().name());
        assertEquals(1, completed.outputGuardrailResults().size());
    }
}
