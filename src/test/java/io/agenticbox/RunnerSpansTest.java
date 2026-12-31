package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Trace;
import io.agenticbox.tracing.Tracing;
import io.agenticbox.tracing.TracingProcessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins the invocation spans the runner opens: one task span per run, one turn span per model
 * turn, both reporting the usage they accumulated. Mirrors {@code run.ts} calling
 * {@code startRunnerInvocationSpans} and closing the spans it opened.
 */
class RunnerSpansTest {

    /** Records every span lifecycle event so a test can assert the emitted tree. */
    static final class Recorder implements TracingProcessor {
        final List<Span<?>> started = new ArrayList<>();
        final List<Span<?>> ended = new ArrayList<>();
        final List<Trace> traces = new ArrayList<>();

        @Override public void onTraceStart(Trace trace) { traces.add(trace); }

        @Override public void onTraceEnd(Trace trace) {}

        @Override public void onSpanStart(Span<?> span) { started.add(span); }

        @Override public void onSpanEnd(Span<?> span) { ended.add(span); }

        @Override public void shutdown(long timeoutMillis) {}

        @Override public void forceFlush() {}
    }

    private final Recorder recorder = new Recorder();

    @BeforeEach
    void installRecorder() {
        Tracing.setTracingDisabled(false);
        Tracing.setTraceProcessors(List.of(recorder));
    }

    @AfterEach
    void restoreProcessors() {
        Tracing.setTraceProcessors(List.of(Tracing.defaultProcessor()));
        io.agenticbox.tracing.SensitiveData.setSensitiveDataLoggingEnabled(true);
    }

    private static Model.ToolSpec spec(String name) {
        return new Model.ToolSpec(name, name, Agent.objectSchema());
    }

    @Test
    void aRunOpensOneTaskSpanAndOneTurnSpanPerModelTurn() {
        var usingTool = new AtomicInteger();
        var tool = new Agent.Tool(spec("measure"), (ctx, args) -> json(args.get("count").intValue() * 2));
        var agent = Agent.builder("writer").action(tool).model(request -> {
            if (usingTool.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("count-1", "measure", json(Map.of("count", 3))));
            }
            return Model.Response.text("There are six.");
        }).build();

        var result = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "Count the items."));
        assertEquals("There are six.", result.finalOutput().asText());

        List<SpanData.TaskSpanData> tasks = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData)
                .map(span -> (SpanData.TaskSpanData) span.spanData())
                .toList();
        List<SpanData.TurnSpanData> turns = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TurnSpanData)
                .map(span -> (SpanData.TurnSpanData) span.spanData())
                .toList();

        assertEquals(1, tasks.size(), "one invocation span per run");
        assertEquals("Agent workflow", tasks.get(0).name(), "the default task span name");
        assertEquals(1, recorder.traces.size(), "the run opens exactly one trace");

        assertEquals(2, turns.size(), "two model turns means two turn spans");
        assertEquals(1, turns.get(0).turn());
        assertEquals(2, turns.get(1).turn());
        assertEquals("writer", turns.get(0).agent_name());

        List<Span<?>> closed = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.TurnSpanData
                        || span.spanData() instanceof SpanData.TaskSpanData)
                .toList();
        assertEquals(3, closed.size(), "both turn spans close first, then the task span");
        assertInstanceOf(SpanData.TurnSpanData.class, closed.get(0).spanData());
        assertInstanceOf(SpanData.TurnSpanData.class, closed.get(1).spanData());
        assertInstanceOf(SpanData.TaskSpanData.class, closed.get(2).spanData());
    }

    @Test
    void theClosedTaskSpanReportsTheUsageTheRunAccumulated() {
        var agent = Agent.builder("writer")
                .model(request -> new Model.Response(
                        List.of(Model.Item.assistant(Agent.json("ok"))),
                        new Model.Usage(1, 7, 3)))
                .build();

        new Runner(List.of(agent)).run("writer", "start");

        SpanData.TaskSpanData task = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData)
                .map(span -> (SpanData.TaskSpanData) span.spanData())
                .findFirst()
                .orElseThrow();
        assertNotNull(task.usage(), "the invocation span owns the run usage");
        assertEquals(7, task.usage().input_tokens());
        assertEquals(3, task.usage().output_tokens());
        assertEquals(1, task.usage().requests());
        assertEquals(10, task.usage().total_tokens());

        SpanData.TurnSpanData turn = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.TurnSpanData)
                .map(span -> (SpanData.TurnSpanData) span.spanData())
                .findFirst()
                .orElseThrow();
        assertEquals(7, turn.usage().input_tokens(), "the turn reports the same response usage");
        assertEquals(0, turn.usage().cached_input_tokens(),
                "no caching was reported so the cached counter stays zero");
    }

    @Test
    void aFailedRunStillClosesItsSpansAndRecordsTheError() {
        var agent = Agent.builder("writer")
                .model(request -> {
                    throw new IllegalStateException("provider exploded");
                })
                .build();

        var failure = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));
        assertNotNull(failure);

        assertEquals(1, recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData).count(),
                "the invocation span closes even when the run fails");
        Span<?> taskSpan = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData)
                .findFirst()
                .orElseThrow();
        assertNotNull(taskSpan.error(), "the failure is attached to the span");
        assertEquals("Error in agent run", taskSpan.error().message());
    }

    @Test
    void theConfiguredWorkflowNameAndTraceIdentityShapeTheTrace() {
        var agent = Agent.builder("writer")
                .model(request -> Model.Response.text("ok"))
                .build();
        var config = Runner.Config.builder()
                .tracing(new Runner.TracingConfig("my-workflow", "trace_x", "group_1", Map.of(), null, false))
                .build();

        new Runner(List.of(agent), config).run("writer", "start");

        assertEquals(1, recorder.traces.size());
        assertEquals("trace_x", recorder.traces.get(0).traceId());
        assertEquals("group_1", recorder.traces.get(0).groupId());
        assertEquals("my-workflow", recorder.traces.get(0).name(), "the workflow name names the trace");
        SpanData.TaskSpanData task = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData)
                .map(span -> (SpanData.TaskSpanData) span.spanData())
                .findFirst()
                .orElseThrow();
        assertEquals("my-workflow", task.name(), "the same name names the invocation span");
    }

    @Test
    void aRunnerWithTracingDisabledStillRunsButEmitsNothing() {
        var agent = Agent.builder("writer")
                .model(request -> Model.Response.text("ok"))
                .build();
        var config = Runner.Config.builder().tracing(Runner.TracingConfig.disabledTracing()).build();

        var result = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent), config).run("writer", "start"));

        assertEquals("ok", result.finalOutput().asText());
        assertEquals(0, recorder.started.size(), "a runner-level opt-out emits no spans");
        assertEquals(0, recorder.traces.size(), "and opens no trace");
    }

    @Test
    void eachToolCallGetsItsOwnFunctionSpanUnderTheTurn() {
        var usingTool = new AtomicInteger();
        var tool = new Agent.Tool(spec("measure"), (ctx, args) -> json(args.get("count").intValue() * 2));
        var agent = Agent.builder("writer").action(tool).model(request -> {
            if (usingTool.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("count-1", "measure", json(Map.of("count", 3))));
            }
            return Model.Response.text("There are six.");
        }).build();

        new Runner(List.of(agent)).run("writer", "Count the items.");

        SpanData.FunctionSpanData function = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.FunctionSpanData)
                .map(span -> (SpanData.FunctionSpanData) span.spanData())
                .findFirst()
                .orElseThrow();
        assertEquals("measure", function.name(), "the span is named after the tool");
        assertTrue(function.input().contains("3"), "the arguments are exported when data is allowed");
        assertEquals("6", function.output(), "the tool result is exported when data is allowed");

        Span<?> functionSpan = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.FunctionSpanData)
                .findFirst()
                .orElseThrow();
        Span<?> turnSpan = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.TurnSpanData)
                .findFirst()
                .orElseThrow();
        assertEquals(turnSpan.spanId(), functionSpan.parentId(), "a tool call nests inside its turn");
    }

    @Test
    void redactedToolDataKeepsArgumentsAndFailuresOutOfTheFunctionSpan() {
        io.agenticbox.tracing.SensitiveData.setSensitiveDataLoggingEnabled(false);
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(spec("explode"), (ctx, args) -> {
                    throw new IllegalStateException("secret=abc");
                }, null, null, null, null,
                        Agent.ToolOptions.builder().raiseOnError().build()))
                .model(request -> Model.Response.of(
                        Model.Response.call("c1", "explode", json(Map.of("count", 1)))))
                .build();

        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));

        Span<?> functionSpan = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.FunctionSpanData)
                .findFirst()
                .orElseThrow();
        SpanData.FunctionSpanData data = (SpanData.FunctionSpanData) functionSpan.spanData();
        assertEquals("", data.input() == null ? "" : data.input(),
                "arguments stay out of the span while tool data is redacted");
        assertEquals("Error running tool", functionSpan.error().message());
        assertEquals("explode", functionSpan.error().data().get("tool_name").asText());
        assertEquals(Runner.REDACTED_TOOL_ERROR_MESSAGE,
                functionSpan.error().data().get("error").asText());
    }

    @Test
    void aHandoffBetweenAgentsExportsItsOwnSpan() {
        var target = Agent.builder("editor").model(request -> Model.Response.text("edited")).build();
        var source = Agent.builder("writer")
                .model(request -> Model.Response.of(Model.Response.call("t", "transfer", Agent.objectSchema())))
                .action(new Agent.Handoff(spec("transfer"), "editor", null, null))
                .build();

        new Runner(List.of(source, target)).run("writer", "original");

        SpanData.HandoffSpanData handoff = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.HandoffSpanData)
                .map(span -> (SpanData.HandoffSpanData) span.spanData())
                .findFirst()
                .orElseThrow();
        assertEquals("writer", handoff.from_agent());
        assertEquals("editor", handoff.to_agent());
        assertEquals(1, recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.HandoffSpanData).count(),
                "the handoff span closes before the transfer completes");
    }

    @Test
    void everyTurnNestsItsSpanInsideOneAgentSpanUnderTheTask() {
        var usingTool = new AtomicInteger();
        var tool = new Agent.Tool(spec("measure"), (ctx, args) -> json(1));
        var agent = Agent.builder("writer").action(tool).model(request -> {
            if (usingTool.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("c1", "measure", json(Map.of("count", 1))));
            }
            return Model.Response.text("done");
        }).build();

        new Runner(List.of(agent)).run("writer", "go");

        List<Span<?>> agents = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.AgentSpanData)
                .toList();
        assertEquals(1, agents.size(), "one agent span covers both turns of the same agent");
        SpanData.AgentSpanData data = (SpanData.AgentSpanData) agents.get(0).spanData();
        assertEquals("writer", data.name());
        assertEquals(List.of("measure"), data.tools(), "the span lists the agent's enabled tools");
        assertEquals(List.of(), data.handoffs());
        assertEquals("text", data.output_type(), "a schema-less agent reports text output");

        Span<?> task = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData)
                .findFirst().orElseThrow();
        assertEquals(task.spanId(), agents.get(0).parentId(), "the agent span nests in the task span");

        List<Span<?>> turns = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TurnSpanData)
                .toList();
        assertEquals(2, turns.size());
        for (Span<?> turn : turns) {
            assertEquals(agents.get(0).spanId(), turn.parentId(), "every turn nests inside the agent span");
        }
        assertEquals(1, recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.AgentSpanData).count(),
                "the agent span closes when the run ends");
    }

    @Test
    void aHandoffClosesTheAgentSpanAndOpensOneForTheNewAgent() {
        var target = Agent.builder("editor").model(request -> Model.Response.text("edited")).build();
        var source = Agent.builder("writer")
                .model(request -> Model.Response.of(Model.Response.call("t", "transfer", Agent.objectSchema())))
                .action(new Agent.Handoff(spec("transfer"), "editor", null, null))
                .build();

        new Runner(List.of(source, target)).run("writer", "original");

        List<String> agentNames = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.AgentSpanData)
                .map(span -> ((SpanData.AgentSpanData) span.spanData()).name())
                .toList();
        assertEquals(List.of("writer", "editor"), agentNames,
                "the departing agent span is closed and the new agent gets its own");
        assertEquals(2, recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.AgentSpanData).count());

        Span<?> task = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData)
                .findFirst().orElseThrow();
        for (Span<?> span : recorder.started) {
            if (span.spanData() instanceof SpanData.AgentSpanData) {
                assertEquals(task.spanId(), span.parentId(), "agent spans stay under the invocation span");
            }
        }
    }

    @Test
    void exceedingMaxTurnsMarksTheAgentSpan() {
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(spec("measure"), (ctx, args) -> json(1)))
                .model(request -> Model.Response.of(Model.Response.call("c1", "measure", json(Map.of()))))
                .build();

        org.junit.jupiter.api.Assertions.assertThrows(RunException.class,
                () -> new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("go")),
                        new Runner.Options(1, null, null, null)));

        Span<?> agentSpan = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.AgentSpanData)
                .findFirst().orElseThrow();
        assertEquals("Max turns exceeded", agentSpan.error().message());
        assertEquals(1, agentSpan.error().data().get("max_turns").asInt());
        assertInstanceOf(SpanData.TaskSpanData.class, recorder.ended.get(recorder.ended.size() - 1).spanData(),
                "the task span still closes last");
    }

    @Test
    void theRunnerSensitiveSwitchKeepsToolDataOutOfSpansAndModelTracing() {
        var observed = new java.util.concurrent.atomic.AtomicReference<io.agenticbox.model.ModelTracing>();
        var usingTool = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(spec("measure"), (ctx, args) -> json(6)))
                .model(request -> {
                    observed.set(request.tracing());
                    if (usingTool.getAndIncrement() == 0) {
                        return Model.Response.of(
                                Model.Response.call("c1", "measure", json(Map.of("count", 3))));
                    }
                    return Model.Response.text("done");
                })
                .build();
        var config = Runner.Config.builder()
                .tracing(Runner.TracingConfig.defaults().includeSensitiveData(false))
                .build();

        new Runner(List.of(agent), config).run("writer", "go");

        assertEquals(io.agenticbox.model.ModelTracing.ENABLED_WITHOUT_DATA, observed.get(),
                "a runner that hides sensitive data asks the model for data-free tracing");
        SpanData.FunctionSpanData data = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.FunctionSpanData)
                .map(span -> (SpanData.FunctionSpanData) span.spanData())
                .findFirst().orElseThrow();
        assertEquals("", data.input() == null ? "" : data.input());
        assertEquals("", data.output() == null ? "" : data.output());
        SpanData.AgentSpanData agentData = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.AgentSpanData)
                .map(span -> (SpanData.AgentSpanData) span.spanData())
                .findFirst().orElseThrow();
        assertEquals(List.of("measure"), agentData.tools(),
                "the agent's shape is still described even without payloads");
    }

    @Test
    void aRunnerWithTracingDisabledTellsTheModelTracingIsOff() {
        var observed = new java.util.concurrent.atomic.AtomicReference<io.agenticbox.model.ModelTracing>();
        var agent = Agent.builder("writer").model(request -> {
            observed.set(request.tracing());
            return Model.Response.text("ok");
        }).build();

        new Runner(List.of(agent), Runner.Config.builder()
                .tracing(Runner.TracingConfig.disabledTracing())
                .build()).run("writer", "go");

        assertEquals(io.agenticbox.model.ModelTracing.DISABLED, observed.get());
    }

    @Test
    void tracingDisabledRunsEmitNoSpans() {
        Tracing.setTracingDisabled(true);
        var agent = Agent.builder("writer")
                .model(request -> Model.Response.text("ok"))
                .build();

        new Runner(List.of(agent)).run("writer", "start");

        assertEquals(0, recorder.started.size(), "a disabled tracing configuration emits nothing");
    }
}
