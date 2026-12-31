package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.model.ModelTracing;
import io.agenticbox.tracing.CreateSpanOptions;
import io.agenticbox.tracing.CreateSpans;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.SpanError;
import io.agenticbox.tracing.Trace;
import io.agenticbox.tracing.TraceOptions;
import io.agenticbox.tracing.Tracing;
import io.agenticbox.tracing.TracingContext;
import io.agenticbox.tracing.TracingJson;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The runner's span bookkeeping, mirroring {@code packages/agentic/src/runner/tracing.ts}.
 *
 * <p>The reference module keeps one task span per runner invocation and one turn span per
 * turn, recording the usage each span owns so the span can report tokens when it closes.
 * Java has no optional-object side tables, so the pair (span, owned usage) is modelled as
 * {@link RunnerSpanLifecycle}; callers hold it explicitly and pass it back into
 * {@link #recordRunnerSpanUsage} and {@link #finishRunnerSpan}.</p>
 *
 * <p>Differences from the reference, all forced by the JVM value types:</p>
 * <ul>
 *   <li>{@code applyTraceOverrides} cannot mutate a {@link Trace} in place, so it returns a
 *       replacement trace (and the rebased current span) instead of mutating and returning the
 *       same pair.</li>
 *   <li>The reference reads {@code agent.outputSchemaName}; JVM callers pass the name in,
 *       because the output schema name lives on the run configuration rather than the agent.</li>
 * </ul>
 */
public final class RunnerTracing {

    private RunnerTracing() {
    }

    /** Mirrors {@code TraceOverrideConfig}. */
    public record TraceOverrideConfig(
            String traceId,
            String workflowName,
            String groupId,
            Map<String, JsonNode> traceMetadata,
            String tracingApiKey) {

        /** No overrides at all, so {@link #applyTraceOverrides} keeps the trace as-is. */
        public static TraceOverrideConfig none() {
            return new TraceOverrideConfig(null, null, null, null, null);
        }

        public TraceOverrideConfig {
            traceMetadata = traceMetadata == null ? null : Map.copyOf(traceMetadata);
        }
    }

    /** Running totals a task or turn span owns, mirroring the reference's usage snapshot. */
    public static final class UsageSnapshot {
        public long requests;
        public long inputTokens;
        public long outputTokens;
        public long totalTokens;
        public long cachedInputTokens;
        public long cacheWriteInputTokens;

        public UsageSnapshot() {
        }

        UsageSnapshot(UsageSnapshot other) {
            this.requests = other.requests;
            this.inputTokens = other.inputTokens;
            this.outputTokens = other.outputTokens;
            this.totalTokens = other.totalTokens;
            this.cachedInputTokens = other.cachedInputTokens;
            this.cacheWriteInputTokens = other.cacheWriteInputTokens;
        }

        /** True when any counter is non-zero; only then does the reference write usage. */
        public boolean hasUsage() {
            return requests != 0 || inputTokens != 0 || outputTokens != 0 || totalTokens != 0
                    || cachedInputTokens != 0 || cacheWriteInputTokens != 0;
        }

        public UsageSnapshot copy() {
            return new UsageSnapshot(this);
        }

        @Override
        public String toString() {
            return "UsageSnapshot[requests=" + requests + ", inputTokens=" + inputTokens
                    + ", outputTokens=" + outputTokens + ", totalTokens=" + totalTokens
                    + ", cachedInputTokens=" + cachedInputTokens
                    + ", cacheWriteInputTokens=" + cacheWriteInputTokens + "]";
        }
    }

    /** A started task or turn span plus the usage it owns, mirroring {@code RunnerSpanLifecycle}. */
    public static final class RunnerSpanLifecycle<T extends SpanData> {
        private final Span<T> span;
        private final UsageSnapshot ownedUsage;

        RunnerSpanLifecycle(Span<T> span, UsageSnapshot ownedUsage) {
            this.span = Objects.requireNonNull(span, "span");
            this.ownedUsage = ownedUsage;
        }

        public Span<T> span() {
            return span;
        }

        public UsageSnapshot ownedUsage() {
            return ownedUsage;
        }
    }

    /** The task span started for a runner invocation, plus the agent span restored for a resume. */
    public record InvocationSpans(
            RunnerSpanLifecycle<SpanData.TaskSpanData> taskSpan,
            Span<SpanData.AgentSpanData> agentSpan) {
    }

    /** The trace after overrides were applied, plus the current span rebased onto it. */
    public record TraceOverrideResult(Trace trace, Span<?> currentSpan) {
    }

    // ------------------------------------------------------------------
    // usage accounting
    // ------------------------------------------------------------------

    private static long sumUsageDetail(Model.Usage usage, String key) {
        long total = 0;
        List<Map<String, Long>> details = usage.inputTokensDetails();
        if (details == null) {
            return 0;
        }
        for (Map<String, Long> entry : details) {
            if (entry == null) {
                continue;
            }
            Long value = entry.get(key);
            if (value != null) {
                total += value;
            }
        }
        return total;
    }

    /** Mirrors {@code snapshotUsage}: the counters a span reports for one increment. */
    public static UsageSnapshot snapshotUsage(Model.Usage usage) {
        Objects.requireNonNull(usage, "usage");
        UsageSnapshot snapshot = new UsageSnapshot();
        snapshot.requests = usage.requests();
        snapshot.inputTokens = usage.inputTokens();
        snapshot.outputTokens = usage.outputTokens();
        snapshot.totalTokens = usage.totalTokens() == null
                ? usage.inputTokens() + usage.outputTokens()
                : usage.totalTokens();
        snapshot.cachedInputTokens = sumUsageDetail(usage, "cached_tokens")
                + sumUsageDetail(usage, "cached_input_tokens");
        snapshot.cacheWriteInputTokens = sumUsageDetail(usage, "cache_write_tokens");
        return snapshot;
    }

    /**
     * Adds one increment to the usage the span owns. A {@code null} lifecycle (tracing never
     * started a span) or a {@code null} increment is a no-op, exactly as in the reference.
     */
    public static void recordRunnerSpanUsage(RunnerSpanLifecycle<?> lifecycle, Model.Usage increment) {
        if (lifecycle == null || increment == null) {
            return;
        }
        UsageSnapshot added = snapshotUsage(increment);
        UsageSnapshot target = lifecycle.ownedUsage();
        target.requests += added.requests;
        target.inputTokens += added.inputTokens;
        target.outputTokens += added.outputTokens;
        target.totalTokens += added.totalTokens;
        target.cachedInputTokens += added.cachedInputTokens;
        target.cacheWriteInputTokens += added.cacheWriteInputTokens;
    }

    // ------------------------------------------------------------------
    // task / turn spans
    // ------------------------------------------------------------------

    /** Starts the task span for a runner invocation and makes it the current span. */
    public static RunnerSpanLifecycle<SpanData.TaskSpanData> startTaskSpan(String name) {
        return startTaskSpan(name, (Span<?>) null, null);
    }

    /** Starts the task span under {@code parent}. */
    public static RunnerSpanLifecycle<SpanData.TaskSpanData> startTaskSpan(String name, Span<?> parent) {
        return startTaskSpan(name, parent, null);
    }

    /** Starts the task span under {@code parent}. */
    public static RunnerSpanLifecycle<SpanData.TaskSpanData> startTaskSpan(String name, Trace parent) {
        return startTaskSpan(name, null, parent);
    }

    private static RunnerSpanLifecycle<SpanData.TaskSpanData> startTaskSpan(
            String name, Span<?> spanParent, Trace traceParent) {
        CreateSpanOptions<SpanData.TaskSpanData> options = CreateSpanOptions.of(
                new SpanData.TaskSpanData(name, null));
        Span<SpanData.TaskSpanData> span = traceParent != null
                ? CreateSpans.createTaskSpan(options, traceParent)
                : CreateSpans.createTaskSpan(options, spanParent);
        span.start();
        TracingContext.setCurrentSpan(span);
        return new RunnerSpanLifecycle<>(span, new UsageSnapshot());
    }

    /** Starts a turn span for {@code turn} of {@code agentName} and makes it current. */
    public static RunnerSpanLifecycle<SpanData.TurnSpanData> startTurnSpan(int turn, String agentName) {
        return startTurnSpan(turn, agentName, null, null);
    }

    /** Starts the turn span under {@code parent}. */
    public static RunnerSpanLifecycle<SpanData.TurnSpanData> startTurnSpan(
            int turn, String agentName, Span<?> parent) {
        return startTurnSpan(turn, agentName, parent, null);
    }

    /** Starts the turn span under {@code parent}. */
    public static RunnerSpanLifecycle<SpanData.TurnSpanData> startTurnSpan(
            int turn, String agentName, Trace parent) {
        return startTurnSpan(turn, agentName, null, parent);
    }

    private static RunnerSpanLifecycle<SpanData.TurnSpanData> startTurnSpan(
            int turn, String agentName, Span<?> spanParent, Trace traceParent) {
        CreateSpanOptions<SpanData.TurnSpanData> options = CreateSpanOptions.of(
                new SpanData.TurnSpanData(turn, agentName, null));
        Span<SpanData.TurnSpanData> span = traceParent != null
                ? CreateSpans.createTurnSpan(options, traceParent)
                : CreateSpans.createTurnSpan(options, spanParent);
        span.start();
        TracingContext.setCurrentSpan(span);
        return new RunnerSpanLifecycle<>(span, new UsageSnapshot());
    }

    /** Reuses the turn span already open for this turn, starting one only when absent. */
    public static RunnerSpanLifecycle<SpanData.TurnSpanData> ensureTurnSpan(
            RunnerSpanLifecycle<SpanData.TurnSpanData> current, int turn, String agentName) {
        return current != null ? current : startTurnSpan(turn, agentName);
    }

    /** {@link #ensureTurnSpan} with an explicit parent for the span it may start. */
    public static RunnerSpanLifecycle<SpanData.TurnSpanData> ensureTurnSpan(
            RunnerSpanLifecycle<SpanData.TurnSpanData> current, int turn, String agentName,
            Span<?> parent) {
        return current != null ? current : startTurnSpan(turn, agentName, parent, null);
    }

    /** {@link #ensureTurnSpan} with an explicit parent for the span it may start. */
    public static RunnerSpanLifecycle<SpanData.TurnSpanData> ensureTurnSpan(
            RunnerSpanLifecycle<SpanData.TurnSpanData> current, int turn, String agentName,
            Trace parent) {
        return current != null ? current : startTurnSpan(turn, agentName, null, parent);
    }

    /**
     * Closes a task or turn span: its owned usage is written into the span payload first (only
     * when something was accumulated), then the span ends and the ambient span is restored.
     */
    public static void finishRunnerSpan(RunnerSpanLifecycle<?> lifecycle) {
        if (lifecycle == null) {
            return;
        }
        UsageSnapshot usage = lifecycle.ownedUsage();
        if (usage.hasUsage()) {
            if (lifecycle.span().spanData() instanceof SpanData.TaskSpanData task) {
                task.usage(new SpanData.TaskUsageData(
                        usage.inputTokens, usage.outputTokens, usage.cachedInputTokens,
                        usage.cacheWriteInputTokens, usage.requests, usage.totalTokens));
            } else if (lifecycle.span().spanData() instanceof SpanData.TurnSpanData turn) {
                turn.usage(new SpanData.TurnUsageData(
                        usage.inputTokens, usage.outputTokens, usage.cachedInputTokens,
                        usage.cacheWriteInputTokens));
            }
        }
        lifecycle.span().end();
        TracingContext.resetCurrentSpan();
    }

    /** Attaches the runner's failure to the span, redacting it unless sensitive data is allowed. */
    public static void setRunnerSpanError(
            RunnerSpanLifecycle<?> lifecycle, Throwable error, boolean traceIncludeSensitiveData) {
        if (lifecycle == null) {
            return;
        }
        com.fasterxml.jackson.databind.node.ObjectNode details = TracingJson.obj();
        details.put("error", getRunnerSpanErrorDetails(error, traceIncludeSensitiveData));
        lifecycle.span().setError(new SpanError("Error in agent run", details));
    }

    /** The message a failed runner span carries: the real error only with sensitive data on. */
    public static String getRunnerSpanErrorDetails(Throwable error, boolean traceIncludeSensitiveData) {
        if (traceIncludeSensitiveData) {
            return String.valueOf(error);
        }
        return "Error";
    }

    // ------------------------------------------------------------------
    // agent spans
    // ------------------------------------------------------------------

    /**
     * Ensures an agent span exists for this agent and refreshes its tool/handoff metadata.
     *
     * <p>The reference mutates an existing span so a resumed run keeps one agent span across
     * turns; here the same in-place refresh works because {@link SpanData.AgentSpanData} is
     * mutable.</p>
     */
    public static Span<SpanData.AgentSpanData> ensureAgentSpan(
            String agentName, List<String> handoffs, List<String> tools, String outputType,
            Span<SpanData.AgentSpanData> currentSpan) {
        return ensureAgentSpan(agentName, handoffs, tools, outputType, currentSpan, null, null);
    }

    /** {@link #ensureAgentSpan} with an explicit parent for the span it may create. */
    public static Span<SpanData.AgentSpanData> ensureAgentSpan(
            String agentName, List<String> handoffs, List<String> tools, String outputType,
            Span<SpanData.AgentSpanData> currentSpan, Span<?> parent) {
        return ensureAgentSpan(agentName, handoffs, tools, outputType, currentSpan, parent, null);
    }

    /** {@link #ensureAgentSpan} with an explicit parent for the span it may create. */
    public static Span<SpanData.AgentSpanData> ensureAgentSpan(
            String agentName, List<String> handoffs, List<String> tools, String outputType,
            Span<SpanData.AgentSpanData> currentSpan, Trace parent) {
        return ensureAgentSpan(agentName, handoffs, tools, outputType, currentSpan, null, parent);
    }

    private static Span<SpanData.AgentSpanData> ensureAgentSpan(
            String agentName, List<String> handoffs, List<String> tools, String outputType,
            Span<SpanData.AgentSpanData> currentSpan, Span<?> spanParent, Trace traceParent) {
        List<String> handoffNames = handoffs == null ? List.of() : List.copyOf(handoffs);
        List<String> toolNames = tools == null ? List.of() : List.copyOf(tools);
        if (currentSpan != null) {
            SpanData.AgentSpanData data = currentSpan.spanData();
            if (data != null) {
                data.handoffs(handoffNames);
                data.tools(toolNames);
            }
            return currentSpan;
        }
        Span<SpanData.AgentSpanData> span = createAgentSpan(
                agentName, handoffNames, toolNames, outputType, spanParent, traceParent);
        span.start();
        TracingContext.setCurrentSpan(span);
        return span;
    }

    private static Span<SpanData.AgentSpanData> createAgentSpan(
            String agentName, List<String> handoffs, List<String> tools, String outputType,
            Span<?> spanParent, Trace traceParent) {
        CreateSpanOptions<SpanData.AgentSpanData> options = CreateSpanOptions.of(
                new SpanData.AgentSpanData(agentName, handoffs, tools, outputType));
        return traceParent != null
                ? CreateSpans.createAgentSpan(options, traceParent)
                : CreateSpans.createAgentSpan(options, spanParent);
    }

    /**
     * Starts the spans a runner invocation opens: the task span always, plus a fresh agent span
     * when the run continues an interrupted turn (the restored span is closed first).
     */
    public static InvocationSpans startRunnerInvocationSpans(
            String name, String agentName, List<String> handoffs, List<String> tools,
            String outputType, Span<SpanData.AgentSpanData> restoredAgentSpan,
            boolean resumeInterruptedTurn, Span<?> parent) {
        return startRunnerInvocationSpans(
                name, agentName, handoffs, tools, outputType, restoredAgentSpan,
                resumeInterruptedTurn, parent, null);
    }

    /** {@link #startRunnerInvocationSpans} with a trace as the parent. */
    public static InvocationSpans startRunnerInvocationSpans(
            String name, String agentName, List<String> handoffs, List<String> tools,
            String outputType, Span<SpanData.AgentSpanData> restoredAgentSpan,
            boolean resumeInterruptedTurn, Trace parent) {
        return startRunnerInvocationSpans(
                name, agentName, handoffs, tools, outputType, restoredAgentSpan,
                resumeInterruptedTurn, null, parent);
    }

    private static InvocationSpans startRunnerInvocationSpans(
            String name, String agentName, List<String> handoffs, List<String> tools,
            String outputType, Span<SpanData.AgentSpanData> restoredAgentSpan,
            boolean resumeInterruptedTurn, Span<?> spanParent, Trace traceParent) {
        if (restoredAgentSpan != null) {
            // The reference ends the restored span before the new invocation takes over; an
            // already closed span makes end() a no-op.
            restoredAgentSpan.end();
        }
        RunnerSpanLifecycle<SpanData.TaskSpanData> taskSpan =
                startTaskSpan(name, spanParent, traceParent);
        Span<SpanData.AgentSpanData> agentSpan = resumeInterruptedTurn
                ? startAgentSpanForInterruptedResume(
                        agentName, handoffs, tools, outputType, restoredAgentSpan, taskSpan.span())
                : null;
        return new InvocationSpans(taskSpan, agentSpan);
    }

    /**
     * Starts a fresh agent span that continues a resumed run, reusing the handoffs, tools and
     * output type recorded on the restored span so the export stays continuous.
     */
    public static Span<SpanData.AgentSpanData> startAgentSpanForInterruptedResume(
            String agentName, List<String> handoffs, List<String> tools, String outputType,
            Span<SpanData.AgentSpanData> restoredSpan, Span<?> parent) {
        SpanData.AgentSpanData restored = restoredSpan != null ? restoredSpan.spanData() : null;
        List<String> restoredHandoffs = restored != null && restored.handoffs() != null
                ? List.copyOf(restored.handoffs())
                : (handoffs == null ? List.of() : List.copyOf(handoffs));
        List<String> restoredTools = restored != null && restored.tools() != null
                ? List.copyOf(restored.tools())
                : (tools == null ? List.of() : List.copyOf(tools));
        String restoredOutputType = restored != null && restored.output_type() != null
                ? restored.output_type() : outputType;
        Span<SpanData.AgentSpanData> span = parent != null
                ? createAgentSpan(agentName, restoredHandoffs, restoredTools, restoredOutputType,
                        parent, null)
                : createAgentSpan(agentName, restoredHandoffs, restoredTools, restoredOutputType,
                        null, null);
        span.start();
        TracingContext.setCurrentSpan(span);
        return span;
    }

    /**
     * Reuses a restored agent span that never closed, otherwise starts a replacement for it.
     * This is how a resumed run continues the same agent span when the checkpoint caught it open.
     */
    public static Span<SpanData.AgentSpanData> ensureActiveAgentSpanForInterruptedResume(
            String agentName, List<String> handoffs, List<String> tools, String outputType,
            Span<SpanData.AgentSpanData> restoredAgentSpan, Span<?> parent) {
        if (restoredAgentSpan != null && restoredAgentSpan.endedAt() == null) {
            TracingContext.setCurrentSpan(restoredAgentSpan);
            return restoredAgentSpan;
        }
        return startAgentSpanForInterruptedResume(
                agentName, handoffs, tools, outputType, restoredAgentSpan, parent);
    }

    // ------------------------------------------------------------------
    // trace overrides
    // ------------------------------------------------------------------

    /**
     * Applies caller-supplied trace overrides. The trace is immutable here, so the result is a
     * replacement trace; when the identity of the trace changed (id, api key or metadata), the
     * current span chain is rebased onto the new trace, as the reference does so exported spans
     * keep their parent chain but land in the new trace.
     */
    public static TraceOverrideResult applyTraceOverrides(
            Trace trace, Span<?> currentSpan, TraceOverrideConfig overrides) {
        Objects.requireNonNull(trace, "trace");
        TraceOverrideConfig config = overrides == null ? TraceOverrideConfig.none() : overrides;

        boolean traceIdOverride = config.traceId() != null && !config.traceId().equals(trace.traceId());
        boolean tracingApiKeyOverride = config.tracingApiKey() != null
                && !config.tracingApiKey().equals(trace.tracingApiKey());
        boolean traceMetadataOverride = config.traceMetadata() != null
                && !config.traceMetadata().equals(trace.metadata());

        String traceId = config.traceId() != null ? config.traceId() : trace.traceId();
        String name = config.workflowName() != null ? config.workflowName() : trace.name();
        String groupId = config.groupId() != null ? config.groupId() : trace.groupId();
        Map<String, JsonNode> metadata = config.traceMetadata() != null
                ? config.traceMetadata() : trace.metadata();
        String tracingApiKey = config.tracingApiKey() != null
                ? config.tracingApiKey() : trace.tracingApiKey();

        Trace replaced = new Trace(
                new TraceOptions(traceId, name, groupId, metadata, trace.started(), tracingApiKey),
                Tracing.defaultProcessor());

        if (currentSpan != null && (traceIdOverride || tracingApiKeyOverride || traceMetadataOverride)) {
            return new TraceOverrideResult(replaced, rebaseSpanChain(currentSpan, replaced));
        }
        return new TraceOverrideResult(replaced, currentSpan);
    }

    /** Re-creates a span (and its {@code previousSpan} chain) under {@code trace}. */
    public static Span<?> rebaseSpanChain(Span<?> span, Trace trace) {
        return rebase(span, trace);
    }

    private static <T extends SpanData> Span<T> rebase(Span<T> span, Trace trace) {
        Span<?> previous = span.previousSpan();
        Span<?> rebasedPrevious = previous != null ? rebase(previous, trace) : null;

        CreateSpanOptions<T> options = new CreateSpanOptions<T>()
                .spanId(span.spanId())
                .parentId(span.parentId())
                .startedAt(span.startedAt())
                .endedAt(span.endedAt())
                .data(span.spanData())
                .error(span.error())
                .tracingApiKey(span.tracingApiKey());
        if (rebasedPrevious != null) {
            options.parentId(rebasedPrevious.spanId());
        }

        Span<T> rebased = rebasedPrevious != null
                ? Tracing.getGlobalTraceProvider().createSpan(options, rebasedPrevious)
                : Tracing.getGlobalTraceProvider().createSpan(options, trace);
        rebased.previousSpan(rebasedPrevious);
        return rebased;
    }

    // ------------------------------------------------------------------
    // model tracing flag
    // ------------------------------------------------------------------

    /** Mirrors {@code getTracing}: the flag handed to model adapters for one request. */
    public static ModelTracing getTracing(boolean tracingDisabled, boolean traceIncludeSensitiveData) {
        return Tracing.modelTracing(tracingDisabled, traceIncludeSensitiveData);
    }
}
