package io.agenticbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.mcp.MCPServer;
import io.agenticbox.mcp.MCPToolApprovalPolicy;
import io.agenticbox.mcp.MCPToolCacheKeyGenerator;
import io.agenticbox.mcp.MCPToolErrorFunction;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class Agent {
    private static final ObjectMapper JSON = new ObjectMapper();
    public static JsonNode json(Object value) { return JSON.valueToTree(value); }

    @FunctionalInterface
    public interface Guardrail { void check(Context context, JsonNode value) throws Exception; }
    public record Context(String runId, String agent, String callId, Cancellation cancellation) {}

    /**
     * Agent-level MCP configuration, mirroring {@code AgentConfiguration.mcpConfig}.
     *
     * <p>{@code includeServerInToolNames} and {@code cacheKeyGenerator} are honored by the
     * runner's automatic per-agent MCP discovery. {@code reservedToolNames} seeds the reserved
     * set; when server-qualified naming is enabled the runner additionally reserves static
     * function/agent tools and enabled handoffs. The approval callback receives the original
     * server, tool name and annotations. When omitted, discovered MCP tools do not request
     * approval (matching the TypeScript default).
     *
     * <p>{@code errorFunctionPresent} distinguishes an omitted agent error function from an
     * explicitly configured {@code null}, which means rethrow. A server-level value, including
     * an explicit null, takes precedence over the agent value.
     *
     * <p>{@code convertSchemasToStrict} is retained; the current adapter applies its own
     * strict-compatibility heuristic.
     */
    public record McpConfig(boolean convertSchemasToStrict,
                            boolean includeServerInToolNames,
                            Set<String> reservedToolNames,
                            MCPToolCacheKeyGenerator cacheKeyGenerator,
                            MCPToolApprovalPolicy toolNeedsApproval,
                            MCPToolErrorFunction errorFunction,
                            boolean errorFunctionPresent) {
        public static final McpConfig DEFAULT =
                new McpConfig(false, false, Set.of(), null, null, null, false);

        public McpConfig {
            reservedToolNames = reservedToolNames == null ? Set.of() : Set.copyOf(reservedToolNames);
        }

        public McpConfig(boolean convertSchemasToStrict, boolean includeServerInToolNames,
                         Set<String> reservedToolNames, MCPToolApprovalPolicy toolNeedsApproval) {
            this(convertSchemasToStrict, includeServerInToolNames, reservedToolNames, null,
                    toolNeedsApproval, null, false);
        }

        public McpConfig(boolean convertSchemasToStrict, boolean includeServerInToolNames,
                         Set<String> reservedToolNames, MCPToolCacheKeyGenerator cacheKeyGenerator,
                         MCPToolApprovalPolicy toolNeedsApproval) {
            this(convertSchemasToStrict, includeServerInToolNames, reservedToolNames,
                    cacheKeyGenerator, toolNeedsApproval, null, false);
        }

        public McpConfig(boolean convertSchemasToStrict, boolean includeServerInToolNames) {
            this(convertSchemasToStrict, includeServerInToolNames, Set.of(), null, null, null, false);
        }

        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private boolean convertSchemasToStrict;
            private boolean includeServerInToolNames;
            private Set<String> reservedToolNames = Set.of();
            private MCPToolCacheKeyGenerator cacheKeyGenerator;
            private MCPToolApprovalPolicy toolNeedsApproval;
            private MCPToolErrorFunction errorFunction;
            private boolean errorFunctionPresent;

            public Builder convertSchemasToStrict(boolean value) { convertSchemasToStrict = value; return this; }
            public Builder includeServerInToolNames(boolean value) { includeServerInToolNames = value; return this; }
            public Builder reservedToolNames(Set<String> value) { reservedToolNames = value == null ? Set.of() : value; return this; }
            public Builder cacheKeyGenerator(MCPToolCacheKeyGenerator value) { cacheKeyGenerator = value; return this; }
            public Builder toolNeedsApproval(MCPToolApprovalPolicy value) { toolNeedsApproval = value; return this; }
            public Builder toolNeedsApproval(boolean value) {
                toolNeedsApproval = value ? (context, tool) -> true : (context, tool) -> false;
                return this;
            }
            /** A null value explicitly disables conversion of MCP failures to tool output. */
            public Builder errorFunction(MCPToolErrorFunction value) {
                errorFunction = value;
                errorFunctionPresent = true;
                return this;
            }
            public McpConfig build() {
                return new McpConfig(convertSchemasToStrict, includeServerInToolNames,
                        reservedToolNames, cacheKeyGenerator, toolNeedsApproval,
                        errorFunction, errorFunctionPresent);
            }
        }
    }

    public sealed interface Action permits Tool, Handoff, AgentTool { Model.ToolSpec spec(); }

    @FunctionalInterface
    public interface Handler { JsonNode run(Context context, JsonNode arguments) throws Exception; }
    @FunctionalInterface
    public interface ApprovalPolicy { boolean required(Context context, JsonNode arguments) throws Exception; }
    @FunctionalInterface
    public interface EnabledPolicy { boolean enabled(Context context) throws Exception; }
    @FunctionalInterface
    public interface ErrorFunction {
        JsonNode recover(Context context, JsonNode arguments, Exception error) throws Exception;
    }
    @FunctionalInterface
    public interface TimeoutErrorFunction {
        JsonNode recover(Context context, io.agenticbox.error.ToolTimeoutException error) throws Exception;
    }

    public enum ToolTimeoutBehavior { ERROR_AS_RESULT, RAISE_EXCEPTION }

    /** Optional function-tool execution controls; wire-level metadata is carried by the model adapter. */
    public record ToolOptions(Long timeoutMs, ToolTimeoutBehavior timeoutBehavior,
                              TimeoutErrorFunction timeoutErrorFunction, EnabledPolicy enabled,
                              ErrorFunction errorFunction, boolean raiseOnError,
                              List<io.agenticbox.tool.ToolGuardrails.InputDefinition> inputGuardrails,
                              List<io.agenticbox.tool.ToolGuardrails.OutputDefinition> outputGuardrails,
                              String approvalDefinitionHash) {
        public static final ToolOptions DEFAULT =
                new ToolOptions(null, null, null, null, null, false, List.of(), List.of(), null);

        public ToolOptions(Long timeoutMs, ToolTimeoutBehavior timeoutBehavior,
                           TimeoutErrorFunction timeoutErrorFunction, EnabledPolicy enabled,
                           ErrorFunction errorFunction, boolean raiseOnError) {
            this(timeoutMs, timeoutBehavior, timeoutErrorFunction, enabled, errorFunction,
                    raiseOnError, List.of(), List.of(), null);
        }

        public ToolOptions(Long timeoutMs, ToolTimeoutBehavior timeoutBehavior,
                           TimeoutErrorFunction timeoutErrorFunction, EnabledPolicy enabled,
                           ErrorFunction errorFunction, boolean raiseOnError,
                           List<io.agenticbox.tool.ToolGuardrails.InputDefinition> inputGuardrails,
                           List<io.agenticbox.tool.ToolGuardrails.OutputDefinition> outputGuardrails) {
            this(timeoutMs, timeoutBehavior, timeoutErrorFunction, enabled, errorFunction,
                    raiseOnError, inputGuardrails, outputGuardrails, null);
        }

        public ToolOptions {
            inputGuardrails = inputGuardrails == null ? List.of() : List.copyOf(inputGuardrails);
            outputGuardrails = outputGuardrails == null ? List.of() : List.copyOf(outputGuardrails);
            if (timeoutMs != null && (timeoutMs <= 0 || timeoutMs > Integer.MAX_VALUE)) {
                throw new io.agenticbox.error.UserError(
                        "timeoutMs must be greater than 0 and no more than " + Integer.MAX_VALUE);
            }
            if (raiseOnError && errorFunction != null) {
                throw new io.agenticbox.error.UserError(
                        "raiseOnError and errorFunction are mutually exclusive");
            }
        }

        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private Long timeoutMs;
            private ToolTimeoutBehavior timeoutBehavior;
            private TimeoutErrorFunction timeoutErrorFunction;
            private EnabledPolicy enabled;
            private ErrorFunction errorFunction;
            private boolean raiseOnError;
            private String approvalDefinitionHash;
            private final List<io.agenticbox.tool.ToolGuardrails.InputDefinition> inputGuardrails =
                    new java.util.ArrayList<>();
            private final List<io.agenticbox.tool.ToolGuardrails.OutputDefinition> outputGuardrails =
                    new java.util.ArrayList<>();

            public Builder timeoutMs(Long value) { timeoutMs = value; return this; }
            public Builder timeoutBehavior(ToolTimeoutBehavior value) { timeoutBehavior = value; return this; }
            public Builder timeoutErrorFunction(TimeoutErrorFunction value) { timeoutErrorFunction = value; return this; }
            public Builder enabled(EnabledPolicy value) { enabled = value; return this; }
            public Builder errorFunction(ErrorFunction value) {
                errorFunction = value;
                raiseOnError = false;
                return this;
            }
            /** Mirrors an explicitly null TypeScript errorFunction: execution failures fail the run. */
            public Builder raiseOnError() { raiseOnError = true; errorFunction = null; return this; }
            public Builder inputGuardrails(
                    List<io.agenticbox.tool.ToolGuardrails.InputDefinition> values) {
                inputGuardrails.clear();
                if (values != null) inputGuardrails.addAll(values);
                return this;
            }
            public Builder inputGuardrail(io.agenticbox.tool.ToolGuardrails.InputDefinition value) {
                inputGuardrails.add(Objects.requireNonNull(value));
                return this;
            }
            public Builder outputGuardrails(
                    List<io.agenticbox.tool.ToolGuardrails.OutputDefinition> values) {
                outputGuardrails.clear();
                if (values != null) outputGuardrails.addAll(values);
                return this;
            }
            public Builder outputGuardrail(io.agenticbox.tool.ToolGuardrails.OutputDefinition value) {
                outputGuardrails.add(Objects.requireNonNull(value));
                return this;
            }
            /** Internal MCP provenance used to bind per-call approval to the advertised definition. */
            public Builder approvalDefinitionHash(String value) {
                approvalDefinitionHash = value;
                return this;
            }
            public ToolOptions build() {
                return new ToolOptions(timeoutMs, timeoutBehavior, timeoutErrorFunction,
                        enabled, errorFunction, raiseOnError, inputGuardrails, outputGuardrails,
                        approvalDefinitionHash);
            }
        }
    }

    public record Tool(Model.ToolSpec spec, Handler handler, ApprovalPolicy approval,
                       Guardrail inputGuard, Guardrail outputGuard, JsonNode outputSchema,
                       ToolOptions options) implements Action {
        public Tool {
            Objects.requireNonNull(spec);
            Objects.requireNonNull(handler);
            outputSchema = Model.copy(outputSchema);
            options = options == null ? ToolOptions.DEFAULT : options;
            boolean structured = !outputSchema.isNull();
            if (structured && options.timeoutBehavior() == ToolTimeoutBehavior.ERROR_AS_RESULT
                    && options.timeoutErrorFunction() == null) {
                throw new io.agenticbox.error.UserError("Function tool '" + spec.name()
                        + "' with an output schema requires timeoutErrorFunction when timeoutBehavior is 'error_as_result'.");
            }
            Schemas.compile(spec.inputSchema());
            Schemas.compile(outputSchema);
        }
        public Tool(Model.ToolSpec spec, Handler handler) { this(spec, handler, null, null, null, null, null); }
        public Tool(Model.ToolSpec spec, Handler handler, ApprovalPolicy approval,
                    Guardrail inputGuard, Guardrail outputGuard, JsonNode outputSchema) {
            this(spec, handler, approval, inputGuard, outputGuard, outputSchema, null);
        }
        @Override public JsonNode outputSchema() { return Model.copy(outputSchema); }
    }

    @FunctionalInterface
    public interface HistoryFilter { List<Model.Item> apply(List<Model.Item> history); }
    public record Handoff(Model.ToolSpec spec, String target, Guardrail onHandoff,
                          HistoryFilter filter, EnabledPolicy enabled) implements Action {
        public Handoff {
            Objects.requireNonNull(spec);
            Objects.requireNonNull(target);
            Schemas.compile(spec.inputSchema());
        }
        public Handoff(Model.ToolSpec spec, String target, Guardrail onHandoff, HistoryFilter filter) {
            this(spec, target, onHandoff, filter, null);
        }
        public Handoff(String name, String description, String target) {
            this(new Model.ToolSpec(name, description, objectSchema()), target, null, null, null);
        }

        /**
         * Field overrides standing in for the TypeScript {@code clone(overrides)} /
         * {@code HandoffCloneOptions}: a null argument keeps the current value, mirroring the
         * optional {@code agentName}/{@code toolName}/{@code onInvokeHandoff}/{@code isEnabled}
         * keys.
         */
        public Handoff cloneWith(Model.ToolSpec newSpec, String newTarget, Guardrail newOnHandoff,
                                 HistoryFilter newFilter, EnabledPolicy newEnabled) {
            return new Handoff(newSpec == null ? spec : newSpec,
                    newTarget == null ? target : newTarget,
                    newOnHandoff == null ? onHandoff : newOnHandoff,
                    newFilter == null ? filter : newFilter,
                    newEnabled == null ? enabled : newEnabled);
        }
    }

    /** Input passed to a structured agent-as-tool input builder. */
    public record AgentToolInputData(Context context, JsonNode arguments, String summary,
                                     JsonNode jsonSchema) {
        public AgentToolInputData {
            arguments = Model.copy(arguments);
            jsonSchema = Model.copy(jsonSchema);
        }
        @Override public JsonNode arguments() { return Model.copy(arguments); }
        @Override public JsonNode jsonSchema() { return Model.copy(jsonSchema); }
    }

    /**
     * Builds nested-agent input. The result may be a {@link String} or a
     * {@code List<Model.Item>}, mirroring the TypeScript input builder contract.
     */
    @FunctionalInterface
    public interface AgentToolInputBuilder {
        Object build(AgentToolInputData input) throws Exception;
    }

    /** Completed nested-run information supplied to a custom output extractor. */
    public record AgentToolOutputData(String runId, Agent agent, JsonNode output,
                                      List<Model.Item> newItems, Model.Usage usage) {
        public AgentToolOutputData { output = Model.copy(output); }
        @Override public JsonNode output() { return Model.copy(output); }
    }

    @FunctionalInterface
    public interface AgentToolOutputExtractor {
        JsonNode extract(AgentToolOutputData output) throws Exception;
    }

    public record AgentTool(Model.ToolSpec spec, String target, ApprovalPolicy approval,
                            EnabledPolicy enabled, AgentToolInputBuilder inputBuilder,
                            AgentToolOutputExtractor outputExtractor,
                            boolean includeInputSchema) implements Action {
        public AgentTool(Model.ToolSpec spec, String target, ApprovalPolicy approval) {
            this(spec, target, approval, null);
        }
        public AgentTool(Model.ToolSpec spec, String target, ApprovalPolicy approval,
                         EnabledPolicy enabled) {
            this(spec, target, approval, enabled, null, null, false);
        }
        public AgentTool {
            Objects.requireNonNull(spec);
            Objects.requireNonNull(target);
            Schemas.compile(spec.inputSchema());
        }
    }

    /** Options for {@link #asTool(AsToolOptions)}. */
    public record AsToolOptions(String toolName, String toolDescription, JsonNode parameters,
                                ApprovalPolicy approval, EnabledPolicy enabled,
                                AgentToolInputBuilder inputBuilder,
                                AgentToolOutputExtractor outputExtractor,
                                boolean includeInputSchema) {
        public AsToolOptions { parameters = Model.copy(parameters); }
        @Override public JsonNode parameters() { return Model.copy(parameters); }
        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private String toolName;
            private String toolDescription = "";
            private JsonNode parameters;
            private ApprovalPolicy approval;
            private EnabledPolicy enabled;
            private AgentToolInputBuilder inputBuilder;
            private AgentToolOutputExtractor outputExtractor;
            private boolean includeInputSchema;

            public Builder toolName(String value) { toolName = value; return this; }
            public Builder toolDescription(String value) { toolDescription = value; return this; }
            public Builder parameters(JsonNode value) { parameters = Model.copy(value); return this; }
            public Builder approval(ApprovalPolicy value) { approval = value; return this; }
            public Builder needsApproval(boolean value) {
                approval = value ? (context, arguments) -> true : (context, arguments) -> false;
                return this;
            }
            public Builder enabled(EnabledPolicy value) { enabled = value; return this; }
            public Builder isEnabled(boolean value) {
                enabled = context -> value;
                return this;
            }
            public Builder inputBuilder(AgentToolInputBuilder value) { inputBuilder = value; return this; }
            public Builder customOutputExtractor(AgentToolOutputExtractor value) {
                outputExtractor = value;
                return this;
            }
            public Builder includeInputSchema(boolean value) { includeInputSchema = value; return this; }
            public AsToolOptions build() {
                return new AsToolOptions(toolName, toolDescription, parameters, approval, enabled,
                        inputBuilder, outputExtractor, includeInputSchema);
            }
        }
    }

    /** Exposes this agent as a callable tool, mirroring {@code Agent.asTool}. */
    public AgentTool asTool(AsToolOptions options) {
        var configured = options == null ? AsToolOptions.builder().build() : options;
        var toolName = configured.toolName() == null || configured.toolName().isBlank()
                ? name : configured.toolName();
        var parameters = configured.parameters() == null
                ? defaultAgentToolInputSchema() : configured.parameters();
        var spec = new Model.ToolSpec(toolName,
                Objects.toString(configured.toolDescription(), ""), parameters);
        return new AgentTool(spec, name, configured.approval(), configured.enabled(),
                configured.inputBuilder(), configured.outputExtractor(),
                configured.includeInputSchema() && configured.parameters() != null);
    }

    public AgentTool asTool() { return asTool(null); }

    private static JsonNode defaultAgentToolInputSchema() {
        var schema = JsonNodeFactory.instance.objectNode();
        schema.put("type", "object");
        var properties = schema.putObject("properties");
        var input = properties.putObject("input");
        input.put("type", "string");
        schema.putArray("required").add("input");
        schema.put("additionalProperties", false);
        return schema;
    }

    public enum ToolUse { CONTINUE, FIRST_RESULT_AS_FINAL }
    public static JsonNode objectSchema() { return JsonNodeFactory.instance.objectNode().put("type", "object"); }

    final String name, instructions, modelName;
    final Model model;
    final Map<String, Action> actions;
    final List<Guardrail> inputGuards, outputGuards;
    final List<io.agenticbox.guardrail.Guardrails.InputDefinition> typedInputGuards;
    final List<io.agenticbox.guardrail.Guardrails.OutputDefinition> typedOutputGuards;
    final JsonNode outputSchema, settings;
    final io.agenticbox.model.ModelSettings modelSettings;
    final ToolUse toolUse;
    final io.agenticbox.tool.ToolUseBehavior toolUseBehavior;
    final List<MCPServer> mcpServers;
    final McpConfig mcpConfig;
    /** Rewrites the prepared model input before every call; null when the agent does not filter. */
    final io.agenticbox.runner.CallModelInputFilter callModelInputFilter;
    /**
     * Whether a hint-free tool choice is requested once this agent has used tools, so a provider
     * cannot keep reusing a stale {@code tool_choice} across turns. Defaults to true.
     */
    final boolean resetToolChoice;

    private Agent(Builder b) {
        name = b.name; instructions = b.instructions; modelName = b.modelName; model = b.model;
        actions = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(b.actions));
        inputGuards = List.copyOf(b.inputGuards); outputGuards = List.copyOf(b.outputGuards);
        typedInputGuards = List.copyOf(b.typedInputGuards);
        typedOutputGuards = List.copyOf(b.typedOutputGuards);
        outputSchema = Model.copy(b.outputSchema); settings = Model.copy(b.settings);
        modelSettings = b.modelSettings; toolUse = b.toolUse;
        toolUseBehavior = b.toolUseBehavior;
        mcpServers = List.copyOf(b.mcpServers);
        mcpConfig = b.mcpConfig == null ? McpConfig.DEFAULT : b.mcpConfig;
        callModelInputFilter = b.callModelInputFilter;
        resetToolChoice = b.resetToolChoice;
        Schemas.compile(outputSchema);
    }
    public String name() { return name; }

    /** The call-model input filter, or {@code null} when the prepared input is sent unchanged. */
    public io.agenticbox.runner.CallModelInputFilter callModelInputFilter() { return callModelInputFilter; }
    /**
     * The custom tool-use behavior, or {@code null} when the agent uses the declarative
     * {@link ToolUse} mode. Exposed on the agent rather than the run loop so a caller can read
     * the effective policy before starting a run.
     */
    public io.agenticbox.tool.ToolUseBehavior toolUseBehavior() { return toolUseBehavior; }
    public ToolUse toolUse() { return toolUse; }

    /**
     * Whether the run stops after the first completed tool call. Mirrors the TypeScript
     * {@code stopOnFirstTool} branch: an explicit behavior wins, and a custom function is
     * resolved per tool batch rather than up front, so it is reported as {@code false} here.
     */
    public boolean stopsOnFirstTool() {
        // The behavior reports its own declarative kind, so this no longer depends on holding the
        // same singleton instance the factory returned.
        if (toolUseBehavior != null) {
            return io.agenticbox.tool.ToolUseBehaviors.STOP_ON_FIRST_TOOL
                    .equals(toolUseBehavior.kind());
        }
        return toolUse == ToolUse.FIRST_RESULT_AS_FINAL;
    }
    /** Whether the run loop drops a stale {@code tool_choice} after this agent used tools. */
    public boolean resetToolChoice() { return resetToolChoice; }
    public List<MCPServer> mcpServers() { return mcpServers; }
    public McpConfig mcpConfig() { return mcpConfig; }
    public static Builder builder(String name) { return new Builder(name); }

    public static final class Builder {
        private final String name;
        private String instructions = "", modelName;
        private Model model;
        private JsonNode outputSchema, settings;
        private io.agenticbox.model.ModelSettings modelSettings;
        private ToolUse toolUse = ToolUse.CONTINUE;
        private io.agenticbox.tool.ToolUseBehavior toolUseBehavior;
        private final Map<String, Action> actions = new LinkedHashMap<>();
        private final java.util.ArrayList<MCPServer> mcpServers = new java.util.ArrayList<>();
        private McpConfig mcpConfig = McpConfig.DEFAULT;
        private io.agenticbox.runner.CallModelInputFilter callModelInputFilter;
        private boolean resetToolChoice = true;
        /** Overrides whether tool usage clears a stale tool choice; the reference default is true. */
        public Builder resetToolChoice(boolean value) { resetToolChoice = value; return this; }
        /** Sets the filter that rewrites the prepared model input before every call. */
        public Builder callModelInputFilter(io.agenticbox.runner.CallModelInputFilter filter) {
            this.callModelInputFilter = Objects.requireNonNull(filter);
            return this;
        }

        /** Removes a previously configured input filter. */
        public Builder withoutCallModelInputFilter() {
            this.callModelInputFilter = null;
            return this;
        }

        private final java.util.ArrayList<Guardrail> inputGuards = new java.util.ArrayList<>();
        private final java.util.ArrayList<Guardrail> outputGuards = new java.util.ArrayList<>();
        private final java.util.ArrayList<io.agenticbox.guardrail.Guardrails.InputDefinition> typedInputGuards =
                new java.util.ArrayList<>();
        private final java.util.ArrayList<io.agenticbox.guardrail.Guardrails.OutputDefinition> typedOutputGuards =
                new java.util.ArrayList<>();

        private Builder(String name) {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("Agent name is required");
            this.name = name;
        }
        public Builder instructions(String value) { instructions = Objects.requireNonNull(value); return this; }
        public Builder model(Model value) { model = Objects.requireNonNull(value); modelName = null; return this; }
        public Builder modelName(String value) { modelName = Objects.requireNonNull(value); model = null; return this; }
        public Builder outputSchema(JsonNode value) { outputSchema = Model.copy(value); return this; }
        public Builder settings(JsonNode value) { settings = Model.copy(value); return this; }
        public Builder settings(io.agenticbox.model.ModelSettings value) {
            modelSettings = Objects.requireNonNull(value);
            return this;
        }
        public Builder toolUse(ToolUse value) { toolUse = Objects.requireNonNull(value); return this; }

        /**
         * Installs a custom tool-use behavior, covering the TypeScript
         * {@code { stopAtToolNames }} and function forms that {@link ToolUse} cannot express.
         * When set, it takes precedence over {@link #toolUse(ToolUse)}.
         */
        public Builder toolUseBehavior(io.agenticbox.tool.ToolUseBehavior value) {
            toolUseBehavior = Objects.requireNonNull(value);
            return this;
        }
        public Builder inputGuard(Guardrail value) { inputGuards.add(Objects.requireNonNull(value)); return this; }
        public Builder outputGuard(Guardrail value) { outputGuards.add(Objects.requireNonNull(value)); return this; }
        public Builder inputGuardrail(io.agenticbox.guardrail.Guardrails.InputDefinition value) {
            typedInputGuards.add(Objects.requireNonNull(value));
            return this;
        }
        public Builder inputGuardrails(
                List<io.agenticbox.guardrail.Guardrails.InputDefinition> values) {
            typedInputGuards.clear();
            if (values != null) typedInputGuards.addAll(values);
            return this;
        }
        public Builder outputGuardrail(io.agenticbox.guardrail.Guardrails.OutputDefinition value) {
            typedOutputGuards.add(Objects.requireNonNull(value));
            return this;
        }
        public Builder outputGuardrails(
                List<io.agenticbox.guardrail.Guardrails.OutputDefinition> values) {
            typedOutputGuards.clear();
            if (values != null) typedOutputGuards.addAll(values);
            return this;
        }
        public Builder action(Action value) {
            var key = value.spec().name();
            if (actions.putIfAbsent(key, value) != null) throw new IllegalArgumentException("Duplicate action: " + key);
            return this;
        }
        public Builder mcpServer(MCPServer value) {
            mcpServers.add(Objects.requireNonNull(value));
            return this;
        }
        public Builder mcpServers(List<MCPServer> values) {
            mcpServers.clear();
            if (values != null) mcpServers.addAll(values);
            return this;
        }
        public Builder mcpConfig(McpConfig value) {
            mcpConfig = Objects.requireNonNull(value);
            return this;
        }
        public Agent build() { return new Agent(this); }
    }
}
