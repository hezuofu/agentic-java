package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.OutputGuardrailTripwireTriggered;
import io.agenticbox.guardrail.Guardrails;
import io.agenticbox.runner.OutputGuardrailBlockedMessages;
import io.agenticbox.runner.ToolErrorFormatter;
import io.agenticbox.runner.ToolErrorFormatterArgs;
import io.agenticbox.runner.ToolErrorKind;
import io.agenticbox.runner.ToolNotFoundBehavior;
import io.agenticbox.tracing.Tracing;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins the per-run and runner-wide options that mirror the remaining {@code RunConfig} /
 * {@code RunOptions} fields: handoff input filter, session input callback, call-model input
 * filter, tool error formatter, blocked-output message, handoff input guardrails, tracing and
 * sandbox configuration, plus their propagation through streaming runs.
 */
class RunnerOptionWiringTest {

    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("lookup", "lookup", Agent.objectSchema());

    private final RunnerSpansTest.Recorder recorder = new RunnerSpansTest.Recorder();

    @BeforeEach
    void installRecorder() {
        Tracing.setTracingDisabled(false);
        Tracing.setTraceProcessors(List.of(recorder));
    }

    @AfterEach
    void restoreProcessors() {
        Tracing.setTraceProcessors(List.of(Tracing.defaultProcessor()));
    }

    @Test
    void configBuilderCarriesEveryOption() {
        ToolErrorFormatter formatter = args -> "x";
        Runner.SessionInputCallback sessionInput = (history, input) -> input;
        var modelInputFilter = io.agenticbox.runner.CallModelInputFilter.of(args -> args.modelData());
        Agent.HistoryFilter handoffFilter = items -> items;
        var sandbox = io.agenticbox.sandbox.client.SandboxRunConfig.forManifest(null);

        var config = Runner.Config.builder()
                .handoffInputFilter(handoffFilter)
                .sessionInputCallback(sessionInput)
                .callModelInputFilter(modelInputFilter)
                .toolErrorFormatter(formatter)
                .outputGuardrailBlockedMessage("blocked")
                .sandbox(sandbox)
                .build();

        assertEquals(handoffFilter, config.handoffInputFilter());
        assertEquals(sessionInput, config.sessionInputCallback());
        assertEquals(modelInputFilter, config.callModelInputFilter());
        assertEquals(formatter, config.toolErrorFormatter());
        assertEquals("blocked", config.outputGuardrailBlockedMessage());
        assertEquals(sandbox, config.sandbox());
        assertNull(Runner.Config.builder().build().toolErrorFormatter());
    }

    @Test
    void toolErrorFormatterFormatsNotFoundResults() {
        var requests = new AtomicInteger();
        var agent = Agent.builder("writer")
                .model(request -> requests.incrementAndGet() == 1
                        ? new Model.Response(List.of(call("c1", "ghost", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0))
                        : text("done"))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolNotFoundBehavior(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL)
                .toolErrorFormatter(args -> {
                    assertEquals(ToolErrorKind.TOOL_NOT_FOUND, args.kind());
                    assertEquals(ToolErrorFormatterArgs.ToolType.FUNCTION, args.toolType());
                    assertEquals("ghost", args.toolName());
                    assertEquals("c1", args.callId());
                    assertEquals("Tool 'ghost' not found.", args.defaultMessage());
                    return "custom:" + args.toolName();
                })
                .build());

        var completed = assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));
        var result = completed.newItems().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).findFirst().orElseThrow();
        assertEquals("custom:ghost", result.data().asText());
    }

    @Test
    void toolErrorFormatterFormatsApprovalRejectionsButPerCallMessageWins() {
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "lookup", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0))
                        : text("done"))
                .action(new Agent.Tool(SPEC, (ctx, args) -> Agent.json("ok"),
                        (ctx, args) -> true, null, null, null))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolErrorFormatter(args -> {
                    assertEquals(ToolErrorKind.APPROVAL_REJECTED, args.kind());
                    return "rejected:" + args.toolName();
                })
                .build());

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), false));
        var result = completed.newItems().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).findFirst().orElseThrow();
        assertEquals("rejected:lookup", result.data().path("error").asText());
    }

    @Test
    void perRunToolErrorFormatterOverridesConfigDefault() {
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "lookup", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0))
                        : text("done"))
                .action(new Agent.Tool(SPEC, (ctx, args) -> Agent.json("ok"),
                        (ctx, args) -> true, null, null, null))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolErrorFormatter(args -> "config")
                .build());

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer",
                List.of(Model.Item.user("start")),
                Runner.Options.defaults().toolErrorFormatter(args -> "run")));
        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), false));
        var result = completed.newItems().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).findFirst().orElseThrow();
        assertEquals("run", result.data().path("error").asText());
    }

    @Test
    void streamingRunsKeepEveryPerRunOption() throws Exception {
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "ghost", Agent.objectSchema())),
                        new Model.Usage(1, 0, 0))
                        : text("done"))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .toolNotFoundBehavior(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL)
                .build());

        var streamed = runner.runStreamed("writer", List.of(Model.Item.user("start")),
                Runner.Options.defaults().toolErrorFormatter(args -> "streamed:" + args.toolName()));
        var completed = assertInstanceOf(Runner.Result.class, streamed.await());
        var result = ((Runner.Completed) completed).newItems().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).findFirst().orElseThrow();
        assertEquals("streamed:ghost", result.data().asText(),
                "the streaming options copy keeps the tool error formatter");
    }

    @Test
    void configSessionInputCallbackRunsWhenTheRunHasNone() {
        var calls = new AtomicInteger();
        Runner.SessionInputCallback callback = (history, input) -> {
            calls.incrementAndGet();
            var merged = new ArrayList<>(history);
            merged.add(Model.Item.user("injected"));
            merged.addAll(input);
            return merged;
        };
        var agent = Agent.builder("writer").model(request -> text("done")).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .sessionInputCallback(callback)
                .build());

        runner.run("writer", "start");
        assertEquals(0, calls.get(), "no session means the callback is not consulted");
        runner.run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(10, new Session.Memory(), null, null));
        assertEquals(1, calls.get(), "the config callback replaces the missing per-run one");
    }

    @Test
    void configCallModelInputFilterRewritesTheModelPayload() {
        var seen = new AtomicReference<List<Model.Item>>();
        var agent = Agent.builder("writer")
                .model(request -> {
                    seen.set(request.history());
                    return text("done");
                })
                .build();
        var filter = io.agenticbox.runner.CallModelInputFilter.of(args -> {
            var payload = (com.fasterxml.jackson.databind.node.ObjectNode) args.modelData().deepCopy();
            var array = payload.putArray("input");
            for (var item : args.modelData().path("input")) {
                if ("USER".equals(item.path("kind").asText())) {
                    var rewritten = item.deepCopy();
                    ((com.fasterxml.jackson.databind.node.ObjectNode) rewritten).put("data", "rewritten");
                    array.add(rewritten);
                } else {
                    array.add(item);
                }
            }
            return payload;
        });
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .callModelInputFilter(filter)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "secret"));
        assertEquals("rewritten", seen.get().get(0).data().asText());
    }

    @Test
    void configHandoffInputFilterAppliesWhenTheHandoffHasNone() {
        var destinationHistory = new AtomicReference<List<Model.Item>>();
        var alpha = Agent.builder("alpha")
                .model(request -> {
                    destinationHistory.set(request.history());
                    return text("alpha done");
                })
                .build();
        var writer = Agent.builder("writer")
                .action(new Agent.Handoff("to_alpha", "transfer", "alpha"))
                .model(request -> new Model.Response(
                        List.of(call("c1", "to_alpha", Agent.json(Map.of()))),
                        new Model.Usage(1, 0, 0)))
                .build();
        Agent.HistoryFilter filter = items -> items.stream()
                .filter(item -> item.kind() != Model.Kind.TOOL_CALL).toList();
        var runner = new Runner(List.of(writer, alpha), Runner.Config.builder()
                .handoffInputFilter(filter)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));
        assertTrue(destinationHistory.get().stream()
                        .noneMatch(item -> item.kind() == Model.Kind.TOOL_CALL),
                "the runner-level filter removes the handoff call from the new agent's history");
    }

    @Test
    void perRunHandoffInputGuardrailsOverrideTheRunnerSwitch() {
        var alpha = Agent.builder("alpha")
                .inputGuardrail(Guardrails.defineInput("block_alpha",
                        data -> Guardrails.FunctionOutput.tripwire(Agent.json("blocked"))))
                .model(request -> text("alpha done"))
                .build();
        var writer = Agent.builder("writer")
                .action(new Agent.Handoff("to_alpha", "transfer", "alpha"))
                .model(request -> new Model.Response(
                        List.of(call("c1", "to_alpha", Agent.json(Map.of()))),
                        new Model.Usage(1, 0, 0)))
                .build();
        var runner = new Runner(List.of(writer, alpha), Runner.Config.builder()
                .runHandoffInputGuardrails(false)
                .build());

        // The runner default skips destination guardrails on handoff.
        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        // The per-run option turns them back on.
        org.junit.jupiter.api.Assertions.assertThrows(
                io.agenticbox.error.InputGuardrailTripwireTriggered.class,
                () -> runner.run("writer", List.of(Model.Item.user("start")),
                        Runner.Options.defaults().runHandoffInputGuardrails(true)));
    }

    @Test
    void configuredBlockedMessageReplacesTheDefaultPlaceholder() {
        var session = new Session.Memory();
        var calls = new int[] {0};
        var agent = Agent.builder("writer")
                .outputGuardrail(Guardrails.defineOutput("block",
                        data -> Guardrails.FunctionOutput.tripwire()))
                .action(new Agent.Tool(SPEC, (ctx, args) -> Agent.json("6"),
                        io.agenticbox.tool.ApprovalPolicies.NEVER, null, null, null))
                .model(request -> ++calls[0] == 1
                        ? Model.Response.of(call("c1", "lookup", Agent.json(Map.of())))
                        : text("candidate"))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .outputGuardrailBlockedMessage("hidden by policy")
                .build());

        try {
            runner.run("writer", List.of(Model.Item.user("start")),
                    new Runner.Options(5, session, null, null));
        } catch (OutputGuardrailTripwireTriggered expected) {
            // the blocked turn ends on the guardrail tripwire
        }

        var result = session.snapshot().items().get(1).data();
        assertEquals("hidden by policy", result.path("output").asText());
        assertFalse(OutputGuardrailBlockedMessages.OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT
                .equals(result.path("output").asText()));
    }

    @Test
    void perRunTracingOverrideDisablesTracing() {
        var agent = Agent.builder("writer").model(request -> text("done")).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .tracing(Runner.TracingConfig.defaults())
                .build());

        runner.run("writer", List.of(Model.Item.user("start")),
                Runner.Options.defaults().tracing(Runner.TracingConfig.disabledTracing()));

        assertTrue(recorder.traces.isEmpty(),
                "the per-run disabled tracing override suppresses the runner's trace");
    }

    @Test
    void perRunTracingOverrideEnablesTracingOnADisabledRunner() {
        var agent = Agent.builder("writer").model(request -> text("done")).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .tracing(Runner.TracingConfig.disabledTracing())
                .build());

        runner.run("writer", List.of(Model.Item.user("start")),
                Runner.Options.defaults().tracing(Runner.TracingConfig.defaults()));

        assertFalse(recorder.traces.isEmpty(),
                "the per-run defaults override the runner's disabled tracing");
    }
}
