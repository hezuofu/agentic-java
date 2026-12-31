package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.state.RunState;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Tracing;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins how tracing survives a checkpoint: the paused run stores its trace and agent span, and the
 * resumed run continues inside the same trace instead of opening a detached one. Mirrors
 * {@code run.ts} restoring {@code _trace}/{@code _currentAgentSpan} and
 * {@code startRunnerInvocationSpans}'s {@code restoredAgentSpan} handling.
 */
class RunnerResumeTracingTest {

    private final RunnerSpansTest.Recorder recorder = new RunnerSpansTest.Recorder();

    /** A durable store so the checkpoint payload is inspectable as JSON. */
    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();

        @Override public void save(String token, String command) { entries.put(token, command); }

        @Override public String take(String token) { return entries.remove(token); }

        String payload(Runner.Paused paused) { return entries.get(paused.checkpoint()); }
    }

    private record Fixture(Runner runner, Store store, Runner.Paused paused) {}

    @BeforeEach
    void installRecorder() {
        Tracing.setTracingDisabled(false);
        Tracing.setTraceProcessors(List.of(recorder));
    }

    @AfterEach
    void restoreProcessors() {
        Tracing.setTraceProcessors(List.of(Tracing.defaultProcessor()));
    }

    private static Model.ToolSpec spec(String name) {
        return new Model.ToolSpec(name, name, Agent.objectSchema());
    }

    /** An agent whose single tool needs approval, so the first run always pauses. */
    private static Fixture fixture(boolean tracingDisabled) {
        var calls = new AtomicInteger();
        var tool = new Agent.Tool(spec("publish"), (ctx, args) -> json("published"),
                (ctx, args) -> true, null, null, null);
        var agent = Agent.builder("writer").action(tool).model(request -> {
            if (calls.getAndIncrement() == 0) {
                return Model.Response.of(Model.Response.call("c1", "publish", json(Map.of())));
            }
            return Model.Response.text("done");
        }).build();
        var store = new Store();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("resume-tracing", store))
                .tracing(tracingDisabled
                        ? Runner.TracingConfig.disabledTracing()
                        : Runner.TracingConfig.defaults())
                .build());
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "go"));
        return new Fixture(runner, store, paused);
    }

    @Test
    void aPausedCheckpointCarriesItsTraceAndAgentSpan() {
        var fixture = fixture(false);

        RunState saved = RunState.fromJson(fixture.store().payload(fixture.paused()));
        assertTrue(saved.hasTrace(), "the checkpoint keeps the trace so a resume can rejoin it");
        assertNotNull(saved.currentAgentSpan(), "the checkpoint keeps the open agent span");

        String traceId = recorder.traces.get(0).traceId();
        assertEquals(traceId, saved.trace().path("id").asText(),
                "the persisted trace is the one the paused run executed in");
        assertEquals("writer", saved.currentAgentSpan().path("span_data").path("name").asText());
        assertEquals(1, recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData).count(),
                "the paused run still opened exactly one invocation span");
    }

    @Test
    void aResumedRunContinuesTheSameTrace() {
        var fixture = fixture(false);
        var runner = fixture.runner();
        var paused = fixture.paused();
        String pausedTraceId = recorder.traces.get(0).traceId();
        String restoredSpanId = RunState.fromJson(fixture.store().payload(paused))
                .currentAgentSpan().path("id").asText();

        recorder.started.clear();
        recorder.ended.clear();
        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), true));
        assertEquals("done", completed.finalOutput().asText());

        assertEquals(2, recorder.traces.size(), "the resume re-announces the restored trace");
        assertEquals(pausedTraceId, recorder.traces.get(1).traceId(),
                "the resumed run stays in the trace the checkpoint recorded");
        assertTrue(recorder.started.stream().allMatch(span -> pausedTraceId.equals(span.traceId())),
                "every span of the resumed run belongs to that trace");

        assertTrue(recorder.ended.stream().anyMatch(span -> restoredSpanId.equals(span.spanId())),
                "the restored agent span is closed rather than abandoned");

        Span<?> task = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TaskSpanData)
                .findFirst().orElseThrow();
        Span<?> agent = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.AgentSpanData)
                .findFirst().orElseThrow();
        assertEquals(task.spanId(), agent.parentId(),
                "the continuing agent span opens under the resumed invocation span");
        assertEquals(List.of("publish"), ((SpanData.AgentSpanData) agent.spanData()).tools(),
                "the continuation keeps the capabilities recorded on the restored span");

        List<Span<?>> turns = recorder.started.stream()
                .filter(span -> span.spanData() instanceof SpanData.TurnSpanData)
                .toList();
        assertFalse(turns.isEmpty());
        for (Span<?> turn : turns) {
            assertEquals(agent.spanId(), turn.parentId(), "turns nest inside the agent span");
        }
    }

    @Test
    void aRunnerWithTracingDisabledPersistsNothingToRestore() {
        var fixture = fixture(true);

        RunState saved = RunState.fromJson(fixture.store().payload(fixture.paused()));
        assertFalse(saved.hasTrace(), "an uninstrumented run stores no trace");
        assertInstanceOf(Runner.Completed.class,
                fixture.runner().resume(fixture.paused().checkpoint(), true));
        assertTrue(recorder.started.isEmpty(), "a disabled runner emits no spans on resume either");
    }
}
