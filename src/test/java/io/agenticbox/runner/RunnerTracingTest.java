package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.model.ModelTracing;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Trace;
import io.agenticbox.tracing.Tracing;
import io.agenticbox.tracing.TracingContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Mirrors {@code packages/agentic/src/runner/tracing.ts}. */
class RunnerTracingTest {

    @BeforeEach
    @AfterEach
    void resetTracing() {
        Tracing.setTracingDisabled(false);
        TracingContext.setTracingContextStorage(null);
    }

    @Test
    void aTaskSpanCarriesItsNameAndBecomesTheCurrentSpan() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TaskSpanData> lifecycle =
                RunnerTracing.startTaskSpan("workflow");

            Span<SpanData.TaskSpanData> span = lifecycle.span();
            assertEquals("task", span.spanData().type());
            assertEquals("workflow", span.spanData().name());
            assertNotNull(span.startedAt(), "the runner starts the span as it opens it");
            assertNull(span.parentId(), "an invocation span hangs off the trace itself");
            assertEquals(trace.traceId(), span.traceId());
            assertSame(span, TracingContext.getCurrentSpan());
            assertFalse(lifecycle.ownedUsage().hasUsage());

            RunnerTracing.finishRunnerSpan(lifecycle);
            assertNotNull(span.endedAt());
            return 0;
        });
    }

    @Test
    void finishingATurnSpanReportsTheUsageItAccumulated() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TurnSpanData> turn =
                RunnerTracing.startTurnSpan(2, "writer");

            RunnerTracing.recordRunnerSpanUsage(turn, new Model.Usage(1, 10, 5));
            RunnerTracing.recordRunnerSpanUsage(turn, new Model.Usage(
                1, 4, 6, 10L,
                List.of(Map.of("cached_tokens", 3L), Map.of("cached_input_tokens", 2L)),
                List.of(),
                List.of()));
            RunnerTracing.finishRunnerSpan(turn);

            SpanData.TurnUsageData usage = turn.span().spanData().usage();
            assertNotNull(usage, "usage is written before the span closes");
            assertEquals(14, usage.input_tokens());
            assertEquals(11, usage.output_tokens());
            assertEquals(5, usage.cached_input_tokens(),
                "cached_tokens and cached_input_tokens add up");
            assertEquals(0, usage.cache_write_input_tokens());

            assertEquals(2, turn.span().spanData().turn());
            assertEquals("writer", turn.span().spanData().agent_name());
            return 0;
        });
    }

    @Test
    void aTaskSpanReportsRequestsAndTotalsRatherThanOnlyTokens() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TaskSpanData> task =
                RunnerTracing.startTaskSpan("workflow");
            RunnerTracing.recordRunnerSpanUsage(task, new Model.Usage(1, 10, 5));
            RunnerTracing.recordRunnerSpanUsage(task, new Model.Usage(1, 2, 3));
            RunnerTracing.finishRunnerSpan(task);

            SpanData.TaskUsageData usage = task.span().spanData().usage();
            assertNotNull(usage);
            assertEquals(2, usage.requests());
            assertEquals(12, usage.input_tokens());
            assertEquals(8, usage.output_tokens());
            assertEquals(20, usage.total_tokens());
            return 0;
        });
    }

    @Test
    void aSpanThatOwnedNoUsageClosesWithoutAUsagePayload() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TaskSpanData> task =
                RunnerTracing.startTaskSpan("workflow");
            RunnerTracing.finishRunnerSpan(task);

            assertNull(task.span().spanData().usage(),
                "an untouched span must not claim zero usage");
            RunnerTracing.recordRunnerSpanUsage(null, new Model.Usage(1, 1, 1));
            RunnerTracing.finishRunnerSpan(null);
            return 0;
        });
    }

    @Test
    void finishingATurnSpanRestoresTheSpanThatWasOpenBeforeIt() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TaskSpanData> task =
                RunnerTracing.startTaskSpan("workflow");
            RunnerTracing.RunnerSpanLifecycle<SpanData.TurnSpanData> turn =
                RunnerTracing.startTurnSpan(1, "writer");
            assertSame(turn.span(), TracingContext.getCurrentSpan());
            assertEquals(task.span().spanId(), turn.span().parentId(),
                "a turn span nests inside the invocation span");

            RunnerTracing.finishRunnerSpan(turn);
            assertSame(task.span(), TracingContext.getCurrentSpan());
            return 0;
        });
    }

    @Test
    void ensureTurnSpanReusesTheOpenTurnInsteadOfStartingASecondOne() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TurnSpanData> first =
                RunnerTracing.startTurnSpan(1, "writer");
            RunnerTracing.RunnerSpanLifecycle<SpanData.TurnSpanData> reused =
                RunnerTracing.ensureTurnSpan(first, 1, "writer");
            assertSame(first, reused);

            RunnerTracing.RunnerSpanLifecycle<SpanData.TurnSpanData> started =
                RunnerTracing.ensureTurnSpan(null, 2, "writer");
            assertEquals(2, started.span().spanData().turn());
            return 0;
        });
    }

    @Test
    void ensureAgentSpanRefreshesToolsAndHandoffsOnTheSpanItAlreadyHas() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.AgentSpanData> first = RunnerTracing.ensureAgentSpan(
                "writer", List.of("helper"), List.of("search"), "text", null);
            assertEquals(List.of("helper"), first.spanData().handoffs());
            assertEquals(List.of("search"), first.spanData().tools());

            Span<SpanData.AgentSpanData> refreshed = RunnerTracing.ensureAgentSpan(
                "writer", List.of("helper", "reviewer"), List.of("search", "shell"), "text", first);
            assertSame(first, refreshed, "a run keeps one agent span across turns");
            assertEquals(List.of("helper", "reviewer"), refreshed.spanData().handoffs());
            assertEquals(List.of("search", "shell"), refreshed.spanData().tools());
            return 0;
        });
    }

    @Test
    void aRunnerFailureIsAttachedToTheSpanButRedactedUnlessSensitiveDataIsAllowed() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TaskSpanData> redacted =
                RunnerTracing.startTaskSpan("workflow");
            RuntimeException failure = new RuntimeException("token=abc");
            RunnerTracing.setRunnerSpanError(redacted, failure, false);
            assertEquals("Error in agent run", redacted.span().error().message());
            assertEquals("Error", redacted.span().error().data().get("error").asText());
            assertEquals("Error", RunnerTracing.getRunnerSpanErrorDetails(failure, false));

            RunnerTracing.RunnerSpanLifecycle<SpanData.TaskSpanData> verbose =
                RunnerTracing.startTaskSpan("workflow");
            RunnerTracing.setRunnerSpanError(verbose, failure, true);
            assertEquals(failure.toString(), verbose.span().error().data().get("error").asText());
            return 0;
        });
    }

    @Test
    void unchangedOverrideConfigKeepsTheCurrentSpanAsItIs() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.AgentSpanData> span = RunnerTracing.ensureAgentSpan(
                "writer", List.of(), List.of(), "text", null);

            RunnerTracing.TraceOverrideResult result = RunnerTracing.applyTraceOverrides(
                trace, span, RunnerTracing.TraceOverrideConfig.none());
            assertSame(span, result.currentSpan());
            assertEquals(trace.traceId(), result.trace().traceId());

            RunnerTracing.TraceOverrideResult renamed = RunnerTracing.applyTraceOverrides(
                trace, span, new RunnerTracing.TraceOverrideConfig(null, "renamed", null, null, null));
            assertEquals("renamed", renamed.trace().name());
            assertSame(span, renamed.currentSpan(), "a rename alone does not invalidate the span");
            return 0;
        });
    }

    @Test
    void aChangedTraceIdRebasesTheWholeSpanChainOntoTheNewTrace() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.AgentSpanData> outer = RunnerTracing.ensureAgentSpan(
                "writer", List.of(), List.of(), "text", null);
            Span<SpanData.AgentSpanData> inner = RunnerTracing.ensureAgentSpan(
                "reviewer", List.of(), List.of(), "text", null);
            assertSame(outer, inner.previousSpan());

            RunnerTracing.TraceOverrideResult result = RunnerTracing.applyTraceOverrides(
                trace, inner, new RunnerTracing.TraceOverrideConfig("trace_override", null, null, null, null));

            assertEquals("trace_override", result.trace().traceId());
            Span<?> rebased = result.currentSpan();
            assertNotNull(rebased);
            assertEquals(inner.spanId(), rebased.spanId(), "the span keeps its identity");
            assertEquals("trace_override", rebased.traceId(), "the span now exports under the new trace");
            assertNotNull(rebased.previousSpan(), "the chain is rebuilt, not dropped");
            assertEquals(outer.spanId(), rebased.previousSpan().spanId());
            assertEquals("trace_override", rebased.previousSpan().traceId());

            // The original chain stays with the original trace so a retry can still use it.
            assertEquals(trace.traceId(), inner.traceId());
            return 0;
        });
    }

    @Test
    void resumingAnInterruptedTurnEndsTheRestoredSpanAndContinuesUnderTheNewInvocation() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.AgentSpanData> restored = RunnerTracing.ensureAgentSpan(
                "writer", List.of("helper"), List.of("search"), "text", null);
            assertNull(restored.endedAt());

            RunnerTracing.InvocationSpans spans = RunnerTracing.startRunnerInvocationSpans(
                "workflow", "writer", List.of("helper"), List.of("search"), "text",
                restored, true, (Span<?>) null);

            assertNotNull(restored.endedAt(), "the restored span is closed before the new one opens");
            Span<SpanData.AgentSpanData> continued = spans.agentSpan();
            assertNotNull(continued);
            assertEquals(List.of("helper"), continued.spanData().handoffs(),
                "the resumed span inherits the restored metadata");
            assertEquals(List.of("search"), continued.spanData().tools());
            assertEquals("text", continued.spanData().output_type());
            assertEquals(spans.taskSpan().span().spanId(), continued.parentId(),
                "the continued agent span hangs off the new invocation span");
            return 0;
        });
    }

    @Test
    void aFreshInvocationOpensNoAgentSpanUnlessItResumes() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.InvocationSpans spans = RunnerTracing.startRunnerInvocationSpans(
                "workflow", "writer", List.of(), List.of(), "text", null, false, (Span<?>) null);
            assertNull(spans.agentSpan());
            assertNotNull(spans.taskSpan().span().startedAt());
            return 0;
        });
    }

    @Test
    void anAgentSpanThatNeverClosedIsReusedForTheInterruptedResume() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.AgentSpanData> open = RunnerTracing.ensureAgentSpan(
                "writer", List.of(), List.of(), "text", null);

            Span<SpanData.AgentSpanData> reused = RunnerTracing.ensureActiveAgentSpanForInterruptedResume(
                "writer", List.of(), List.of(), "text", open, (Span<?>) null);
            assertSame(open, reused);
            assertSame(open, TracingContext.getCurrentSpan());
            assertNull(open.endedAt());

            open.end();
            Span<SpanData.AgentSpanData> replacement =
                RunnerTracing.ensureActiveAgentSpanForInterruptedResume(
                    "writer", List.of("helper"), List.of("search"), "json", open, (Span<?>) null);
            assertNotNull(replacement);
            assertFalse(replacement == open, "a closed span is replaced rather than reopened");
            assertEquals("text", replacement.spanData().output_type(),
                "the restored span's output type wins over the agent's current schema name");
            return 0;
        });
    }

    @Test
    void modelTracingFlagsFollowTheDisabledAndSensitiveDataSwitches() {
        assertEquals(ModelTracing.DISABLED, RunnerTracing.getTracing(true, false));
        assertEquals(ModelTracing.DISABLED, RunnerTracing.getTracing(true, true));
        assertEquals(ModelTracing.ENABLED_WITHOUT_DATA, RunnerTracing.getTracing(false, false));
        assertEquals(ModelTracing.ENABLED, RunnerTracing.getTracing(false, true));
    }

    @Test
    void aTaskSpanStartedUnderAnExplicitTraceHangsOffThatTrace() {
        TracingContext.withTrace("wf", trace -> {
            RunnerTracing.RunnerSpanLifecycle<SpanData.TaskSpanData> task =
                RunnerTracing.startTaskSpan("workflow", trace);
            assertEquals(trace.traceId(), task.span().traceId());
            assertNull(task.span().parentId(), "the trace itself is the parent");
            return 0;
        });
    }
}
