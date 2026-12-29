package io.agenticbox.tracing;

import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Span factory helpers mirroring {@code packages/agentic/src/tracing/createSpans.ts}.
 *
 * <p>{@code createXSpan} returns an un-started span; {@code withXSpan} starts the
 * span, runs the callback, ends the span, and attaches errors to the span on
 * failure.</p>
 */
public final class CreateSpans {
    private CreateSpans() {
    }

    // ------------------------------------------------------------------
    // response
    // ------------------------------------------------------------------

    public static Span<SpanData.ResponseSpanData> createResponseSpan() {
        return createResponseSpan((CreateSpanOptions<SpanData.ResponseSpanData>) null, (Span<?>) null);
    }

    public static Span<SpanData.ResponseSpanData> createResponseSpan(
            CreateSpanOptions<SpanData.ResponseSpanData> options) {
        return createResponseSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.ResponseSpanData> createResponseSpan(
            CreateSpanOptions<SpanData.ResponseSpanData> options, Span<?> parent) {
        CreateSpanOptions<SpanData.ResponseSpanData> merged = merge(options,
                new SpanData.ResponseSpanData(null, null, null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.ResponseSpanData> createResponseSpan(
            CreateSpanOptions<SpanData.ResponseSpanData> options, Trace parent) {
        CreateSpanOptions<SpanData.ResponseSpanData> merged = merge(options,
                new SpanData.ResponseSpanData(null, null, null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withResponseSpan(Function<Span<SpanData.ResponseSpanData>, T> callback) {
        return withSpan(callback, () -> createResponseSpan());
    }

    public static <T> T withResponseSpan(Function<Span<SpanData.ResponseSpanData>, T> callback,
                                         CreateSpanOptions<SpanData.ResponseSpanData> options) {
        return withSpan(callback, () -> createResponseSpan(options));
    }

    public static <T> T withResponseSpan(Function<Span<SpanData.ResponseSpanData>, T> callback,
                                         CreateSpanOptions<SpanData.ResponseSpanData> options, Span<?> parent) {
        return withSpan(callback, () -> createResponseSpan(options, parent));
    }

    // ------------------------------------------------------------------
    // agent
    // ------------------------------------------------------------------

    public static Span<SpanData.AgentSpanData> createAgentSpan() {
        return createAgentSpan((CreateSpanOptions<SpanData.AgentSpanData>) null, (Span<?>) null);
    }

    public static Span<SpanData.AgentSpanData> createAgentSpan(
            CreateSpanOptions<SpanData.AgentSpanData> options) {
        return createAgentSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.AgentSpanData> createAgentSpan(
            CreateSpanOptions<SpanData.AgentSpanData> options, Span<?> parent) {
        SpanData.AgentSpanData provided = options != null ? options.data : null;
        String name = provided != null && provided.name() != null ? provided.name() : "Agent";
        CreateSpanOptions<SpanData.AgentSpanData> merged = merge(options,
                new SpanData.AgentSpanData(name, provided != null ? provided.handoffs() : null,
                        provided != null ? provided.tools() : null,
                        provided != null ? provided.output_type() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.AgentSpanData> createAgentSpan(
            CreateSpanOptions<SpanData.AgentSpanData> options, Trace parent) {
        SpanData.AgentSpanData provided = options != null ? options.data : null;
        String name = provided != null && provided.name() != null ? provided.name() : "Agent";
        CreateSpanOptions<SpanData.AgentSpanData> merged = merge(options,
                new SpanData.AgentSpanData(name, provided != null ? provided.handoffs() : null,
                        provided != null ? provided.tools() : null,
                        provided != null ? provided.output_type() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withAgentSpan(Function<Span<SpanData.AgentSpanData>, T> callback) {
        return withSpan(callback, () -> createAgentSpan());
    }

    public static <T> T withAgentSpan(Function<Span<SpanData.AgentSpanData>, T> callback,
                                      CreateSpanOptions<SpanData.AgentSpanData> options) {
        return withSpan(callback, () -> createAgentSpan(options));
    }

    public static <T> T withAgentSpan(Function<Span<SpanData.AgentSpanData>, T> callback,
                                      CreateSpanOptions<SpanData.AgentSpanData> options, Span<?> parent) {
        return withSpan(callback, () -> createAgentSpan(options, parent));
    }

    // ------------------------------------------------------------------
    // task
    // ------------------------------------------------------------------

    public static Span<SpanData.TaskSpanData> createTaskSpan() {
        return createTaskSpan((CreateSpanOptions<SpanData.TaskSpanData>) null, (Span<?>) null);
    }

    public static Span<SpanData.TaskSpanData> createTaskSpan(CreateSpanOptions<SpanData.TaskSpanData> options) {
        return createTaskSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.TaskSpanData> createTaskSpan(CreateSpanOptions<SpanData.TaskSpanData> options,
                                                             Span<?> parent) {
        SpanData.TaskSpanData provided = options != null ? options.data : null;
        String name = provided != null && provided.name() != null ? provided.name() : "Agent workflow";
        CreateSpanOptions<SpanData.TaskSpanData> merged = merge(options,
                new SpanData.TaskSpanData(name, provided != null ? provided.usage() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.TaskSpanData> createTaskSpan(CreateSpanOptions<SpanData.TaskSpanData> options,
                                                             Trace parent) {
        SpanData.TaskSpanData provided = options != null ? options.data : null;
        String name = provided != null && provided.name() != null ? provided.name() : "Agent workflow";
        CreateSpanOptions<SpanData.TaskSpanData> merged = merge(options,
                new SpanData.TaskSpanData(name, provided != null ? provided.usage() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withTaskSpan(Function<Span<SpanData.TaskSpanData>, T> callback) {
        return withSpan(callback, () -> createTaskSpan());
    }

    public static <T> T withTaskSpan(Function<Span<SpanData.TaskSpanData>, T> callback,
                                     CreateSpanOptions<SpanData.TaskSpanData> options) {
        return withSpan(callback, () -> createTaskSpan(options));
    }

    // ------------------------------------------------------------------
    // turn
    // ------------------------------------------------------------------

    public static Span<SpanData.TurnSpanData> createTurnSpan(CreateSpanOptions<SpanData.TurnSpanData> options) {
        return createTurnSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.TurnSpanData> createTurnSpan(CreateSpanOptions<SpanData.TurnSpanData> options,
                                                             Span<?> parent) {
        SpanData.TurnSpanData provided = options != null ? options.data : null;
        int turn = provided != null ? provided.turn() : 0;
        String agentName = provided != null ? provided.agent_name() : null;
        CreateSpanOptions<SpanData.TurnSpanData> merged = merge(options,
                new SpanData.TurnSpanData(turn, agentName, provided != null ? provided.usage() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.TurnSpanData> createTurnSpan(CreateSpanOptions<SpanData.TurnSpanData> options,
                                                             Trace parent) {
        SpanData.TurnSpanData provided = options != null ? options.data : null;
        int turn = provided != null ? provided.turn() : 0;
        String agentName = provided != null ? provided.agent_name() : null;
        CreateSpanOptions<SpanData.TurnSpanData> merged = merge(options,
                new SpanData.TurnSpanData(turn, agentName, provided != null ? provided.usage() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withTurnSpan(Function<Span<SpanData.TurnSpanData>, T> callback,
                                     CreateSpanOptions<SpanData.TurnSpanData> options) {
        return withSpan(callback, () -> createTurnSpan(options));
    }

    // ------------------------------------------------------------------
    // function
    // ------------------------------------------------------------------

    public static Span<SpanData.FunctionSpanData> createFunctionSpan(CreateSpanOptions<SpanData.FunctionSpanData> options) {
        return createFunctionSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.FunctionSpanData> createFunctionSpan(CreateSpanOptions<SpanData.FunctionSpanData> options,
                                                                     Span<?> parent) {
        SpanData.FunctionSpanData provided = options != null ? options.data : null;
        String name = provided != null ? provided.name() : null;
        String input = provided != null && provided.input() != null ? provided.input() : "";
        String output = provided != null && provided.output() != null ? provided.output() : "";
        CreateSpanOptions<SpanData.FunctionSpanData> merged = merge(options,
                new SpanData.FunctionSpanData(name, input, output,
                        provided != null ? provided.mcp_data() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.FunctionSpanData> createFunctionSpan(CreateSpanOptions<SpanData.FunctionSpanData> options,
                                                                     Trace parent) {
        SpanData.FunctionSpanData provided = options != null ? options.data : null;
        String name = provided != null ? provided.name() : null;
        String input = provided != null && provided.input() != null ? provided.input() : "";
        String output = provided != null && provided.output() != null ? provided.output() : "";
        CreateSpanOptions<SpanData.FunctionSpanData> merged = merge(options,
                new SpanData.FunctionSpanData(name, input, output,
                        provided != null ? provided.mcp_data() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withFunctionSpan(Function<Span<SpanData.FunctionSpanData>, T> callback,
                                         CreateSpanOptions<SpanData.FunctionSpanData> options) {
        return withSpan(callback, () -> createFunctionSpan(options));
    }

    // ------------------------------------------------------------------
    // handoff
    // ------------------------------------------------------------------

    public static Span<SpanData.HandoffSpanData> createHandoffSpan() {
        return createHandoffSpan((CreateSpanOptions<SpanData.HandoffSpanData>) null, (Span<?>) null);
    }

    public static Span<SpanData.HandoffSpanData> createHandoffSpan(CreateSpanOptions<SpanData.HandoffSpanData> options) {
        return createHandoffSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.HandoffSpanData> createHandoffSpan(CreateSpanOptions<SpanData.HandoffSpanData> options,
                                                                   Span<?> parent) {
        SpanData.HandoffSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.HandoffSpanData> merged = merge(options,
                new SpanData.HandoffSpanData(provided != null ? provided.from_agent() : null,
                        provided != null ? provided.to_agent() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.HandoffSpanData> createHandoffSpan(CreateSpanOptions<SpanData.HandoffSpanData> options,
                                                                   Trace parent) {
        SpanData.HandoffSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.HandoffSpanData> merged = merge(options,
                new SpanData.HandoffSpanData(provided != null ? provided.from_agent() : null,
                        provided != null ? provided.to_agent() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withHandoffSpan(Function<Span<SpanData.HandoffSpanData>, T> callback) {
        return withSpan(callback, () -> createHandoffSpan());
    }

    public static <T> T withHandoffSpan(Function<Span<SpanData.HandoffSpanData>, T> callback,
                                        CreateSpanOptions<SpanData.HandoffSpanData> options) {
        return withSpan(callback, () -> createHandoffSpan(options));
    }

    // ------------------------------------------------------------------
    // generation
    // ------------------------------------------------------------------

    public static Span<SpanData.GenerationSpanData> createGenerationSpan() {
        return createGenerationSpan((CreateSpanOptions<SpanData.GenerationSpanData>) null, (Span<?>) null);
    }

    public static Span<SpanData.GenerationSpanData> createGenerationSpan(
            CreateSpanOptions<SpanData.GenerationSpanData> options) {
        return createGenerationSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.GenerationSpanData> createGenerationSpan(
            CreateSpanOptions<SpanData.GenerationSpanData> options, Span<?> parent) {
        SpanData.GenerationSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.GenerationSpanData> merged = merge(options,
                new SpanData.GenerationSpanData(provided != null ? provided.input() : null,
                        provided != null ? provided.output() : null,
                        provided != null ? provided.tools() : null,
                        provided != null ? provided.model() : null,
                        provided != null ? provided.model_config() : null,
                        provided != null ? provided.usage() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.GenerationSpanData> createGenerationSpan(
            CreateSpanOptions<SpanData.GenerationSpanData> options, Trace parent) {
        SpanData.GenerationSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.GenerationSpanData> merged = merge(options,
                new SpanData.GenerationSpanData(provided != null ? provided.input() : null,
                        provided != null ? provided.output() : null,
                        provided != null ? provided.tools() : null,
                        provided != null ? provided.model() : null,
                        provided != null ? provided.model_config() : null,
                        provided != null ? provided.usage() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withGenerationSpan(Function<Span<SpanData.GenerationSpanData>, T> callback) {
        return withSpan(callback, () -> createGenerationSpan());
    }

    public static <T> T withGenerationSpan(Function<Span<SpanData.GenerationSpanData>, T> callback,
                                           CreateSpanOptions<SpanData.GenerationSpanData> options) {
        return withSpan(callback, () -> createGenerationSpan(options));
    }

    // ------------------------------------------------------------------
    // custom
    // ------------------------------------------------------------------

    public static Span<SpanData.CustomSpanData> createCustomSpan(CreateSpanOptions<SpanData.CustomSpanData> options) {
        return createCustomSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.CustomSpanData> createCustomSpan(CreateSpanOptions<SpanData.CustomSpanData> options,
                                                                 Span<?> parent) {
        SpanData.CustomSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.CustomSpanData> merged = merge(options,
                new SpanData.CustomSpanData(provided != null ? provided.name() : null,
                        provided != null ? provided.data() : TracingJson.obj()));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.CustomSpanData> createCustomSpan(CreateSpanOptions<SpanData.CustomSpanData> options,
                                                                 Trace parent) {
        SpanData.CustomSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.CustomSpanData> merged = merge(options,
                new SpanData.CustomSpanData(provided != null ? provided.name() : null,
                        provided != null ? provided.data() : TracingJson.obj()));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withCustomSpan(Function<Span<SpanData.CustomSpanData>, T> callback,
                                       CreateSpanOptions<SpanData.CustomSpanData> options) {
        return withSpan(callback, () -> createCustomSpan(options));
    }

    // ------------------------------------------------------------------
    // guardrail
    // ------------------------------------------------------------------

    public static Span<SpanData.GuardrailSpanData> createGuardrailSpan(CreateSpanOptions<SpanData.GuardrailSpanData> options) {
        return createGuardrailSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.GuardrailSpanData> createGuardrailSpan(CreateSpanOptions<SpanData.GuardrailSpanData> options,
                                                                       Span<?> parent) {
        SpanData.GuardrailSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.GuardrailSpanData> merged = merge(options,
                new SpanData.GuardrailSpanData(provided != null ? provided.name() : null,
                        provided != null && provided.triggered()));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.GuardrailSpanData> createGuardrailSpan(CreateSpanOptions<SpanData.GuardrailSpanData> options,
                                                                       Trace parent) {
        SpanData.GuardrailSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.GuardrailSpanData> merged = merge(options,
                new SpanData.GuardrailSpanData(provided != null ? provided.name() : null,
                        provided != null && provided.triggered()));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withGuardrailSpan(Function<Span<SpanData.GuardrailSpanData>, T> callback,
                                          CreateSpanOptions<SpanData.GuardrailSpanData> options) {
        return withSpan(callback, () -> createGuardrailSpan(options));
    }

    // ------------------------------------------------------------------
    // transcription
    // ------------------------------------------------------------------

    public static Span<SpanData.TranscriptionSpanData> createTranscriptionSpan(
            CreateSpanOptions<SpanData.TranscriptionSpanData> options) {
        return createTranscriptionSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.TranscriptionSpanData> createTranscriptionSpan(
            CreateSpanOptions<SpanData.TranscriptionSpanData> options, Span<?> parent) {
        SpanData.TranscriptionSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.TranscriptionSpanData> merged = merge(options,
                new SpanData.TranscriptionSpanData(provided != null ? provided.input() : null,
                        provided != null ? provided.output() : null,
                        provided != null ? provided.model() : null,
                        provided != null ? provided.model_config() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.TranscriptionSpanData> createTranscriptionSpan(
            CreateSpanOptions<SpanData.TranscriptionSpanData> options, Trace parent) {
        SpanData.TranscriptionSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.TranscriptionSpanData> merged = merge(options,
                new SpanData.TranscriptionSpanData(provided != null ? provided.input() : null,
                        provided != null ? provided.output() : null,
                        provided != null ? provided.model() : null,
                        provided != null ? provided.model_config() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withTranscriptionSpan(Function<Span<SpanData.TranscriptionSpanData>, T> callback,
                                              CreateSpanOptions<SpanData.TranscriptionSpanData> options) {
        return withSpan(callback, () -> createTranscriptionSpan(options));
    }

    // ------------------------------------------------------------------
    // speech
    // ------------------------------------------------------------------

    public static Span<SpanData.SpeechSpanData> createSpeechSpan(CreateSpanOptions<SpanData.SpeechSpanData> options) {
        return createSpeechSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.SpeechSpanData> createSpeechSpan(CreateSpanOptions<SpanData.SpeechSpanData> options,
                                                                 Span<?> parent) {
        SpanData.SpeechSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.SpeechSpanData> merged = merge(options,
                new SpanData.SpeechSpanData(provided != null ? provided.input() : null,
                        provided != null ? provided.output() : null,
                        provided != null ? provided.model() : null,
                        provided != null ? provided.model_config() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.SpeechSpanData> createSpeechSpan(CreateSpanOptions<SpanData.SpeechSpanData> options,
                                                                 Trace parent) {
        SpanData.SpeechSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.SpeechSpanData> merged = merge(options,
                new SpanData.SpeechSpanData(provided != null ? provided.input() : null,
                        provided != null ? provided.output() : null,
                        provided != null ? provided.model() : null,
                        provided != null ? provided.model_config() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withSpeechSpan(Function<Span<SpanData.SpeechSpanData>, T> callback,
                                       CreateSpanOptions<SpanData.SpeechSpanData> options) {
        return withSpan(callback, () -> createSpeechSpan(options));
    }

    // ------------------------------------------------------------------
    // speech group
    // ------------------------------------------------------------------

    public static Span<SpanData.SpeechGroupSpanData> createSpeechGroupSpan() {
        return createSpeechGroupSpan((CreateSpanOptions<SpanData.SpeechGroupSpanData>) null, (Span<?>) null);
    }

    public static Span<SpanData.SpeechGroupSpanData> createSpeechGroupSpan(
            CreateSpanOptions<SpanData.SpeechGroupSpanData> options) {
        return createSpeechGroupSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.SpeechGroupSpanData> createSpeechGroupSpan(
            CreateSpanOptions<SpanData.SpeechGroupSpanData> options, Span<?> parent) {
        SpanData.SpeechGroupSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.SpeechGroupSpanData> merged = merge(options,
                new SpanData.SpeechGroupSpanData(provided != null ? provided.input() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.SpeechGroupSpanData> createSpeechGroupSpan(
            CreateSpanOptions<SpanData.SpeechGroupSpanData> options, Trace parent) {
        SpanData.SpeechGroupSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.SpeechGroupSpanData> merged = merge(options,
                new SpanData.SpeechGroupSpanData(provided != null ? provided.input() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withSpeechGroupSpan(Function<Span<SpanData.SpeechGroupSpanData>, T> callback) {
        return withSpan(callback, () -> createSpeechGroupSpan());
    }

    // ------------------------------------------------------------------
    // mcp_tools
    // ------------------------------------------------------------------

    public static Span<SpanData.MCPListToolsSpanData> createMCPListToolsSpan() {
        return createMCPListToolsSpan((CreateSpanOptions<SpanData.MCPListToolsSpanData>) null, (Span<?>) null);
    }

    public static Span<SpanData.MCPListToolsSpanData> createMCPListToolsSpan(
            CreateSpanOptions<SpanData.MCPListToolsSpanData> options) {
        return createMCPListToolsSpan(options, (Span<?>) null);
    }

    public static Span<SpanData.MCPListToolsSpanData> createMCPListToolsSpan(
            CreateSpanOptions<SpanData.MCPListToolsSpanData> options, Span<?> parent) {
        SpanData.MCPListToolsSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.MCPListToolsSpanData> merged = merge(options,
                new SpanData.MCPListToolsSpanData(provided != null ? provided.server() : null,
                        provided != null ? provided.result() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static Span<SpanData.MCPListToolsSpanData> createMCPListToolsSpan(
            CreateSpanOptions<SpanData.MCPListToolsSpanData> options, Trace parent) {
        SpanData.MCPListToolsSpanData provided = options != null ? options.data : null;
        CreateSpanOptions<SpanData.MCPListToolsSpanData> merged = merge(options,
                new SpanData.MCPListToolsSpanData(provided != null ? provided.server() : null,
                        provided != null ? provided.result() : null));
        return Tracing.getGlobalTraceProvider().createSpan(merged, parent);
    }

    public static <T> T withMCPListToolsSpan(Function<Span<SpanData.MCPListToolsSpanData>, T> callback) {
        return withSpan(callback, () -> createMCPListToolsSpan());
    }

    // ------------------------------------------------------------------
    // shared helpers
    // ------------------------------------------------------------------

    /** Merges caller options over a default data payload, preserving caller-provided options. */
    private static <TData extends SpanData> CreateSpanOptions<TData> merge(
            CreateSpanOptions<TData> options, TData defaultData) {
        CreateSpanOptions<TData> merged = new CreateSpanOptions<>();
        if (options != null) {
            merged.traceId = options.traceId;
            merged.spanId = options.spanId;
            merged.parentId = options.parentId;
            merged.data = options.data != null ? options.data : defaultData;
            merged.traceMetadata = options.traceMetadata;
            merged.startedAt = options.startedAt;
            merged.endedAt = options.endedAt;
            merged.error = options.error;
            merged.tracingApiKey = options.tracingApiKey;
            merged.disabled = options.disabled;
        } else {
            merged.data = defaultData;
        }
        return merged;
    }

    private static <TData extends SpanData, T> T withSpan(
            Function<Span<TData>, T> callback, Supplier<Span<TData>> creator) {
        return TracingContext.withNewSpanContext(() -> {
            Span<TData> span = creator.get();
            TracingContext.setCurrentSpan(span);
            try {
                span.start();
                T result = callback.apply(span);
                span.end();
                TracingContext.resetCurrentSpan();
                return result;
            } catch (RuntimeException error) {
                if (span.error() == null) {
                    span.setError(errorToSpanError(error));
                }
                span.end();
                TracingContext.resetCurrentSpan();
                throw error;
            }
        });
    }

    private static SpanError errorToSpanError(Throwable error) {
        String message = error != null && error.getMessage() != null
                ? error.getMessage()
                : String.valueOf(error);
        return new SpanError(message, null);
    }
}
