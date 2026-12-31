package io.agenticbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

@FunctionalInterface
public interface Model {
    Response respond(Request request) throws Exception;
    default Response stream(Request request, Consumer<String> textDelta) throws Exception {
        return respond(request);
    }

    /** Optional provider-specific retry and replay-safety advice. */
    default io.agenticbox.model.ModelRetryAdvice getRetryAdvice(
            io.agenticbox.model.ModelRetryAdviceRequest request) throws Exception {
        return null;
    }

    /**
     * Who owns the settings defaults: {@link #STANDARD} lets the run layer apply the resolved model's
     * family defaults, while {@link #ADAPTER} means the adapter already applies them and the run must
     * not add any of its own. Mirrors the reference's {@code modelSettingsPolicy}.
     */
    default SettingsPolicy settingsPolicy() { return SettingsPolicy.STANDARD; }

    /** The two owners of model-settings defaults. */
    enum SettingsPolicy { STANDARD, ADAPTER }

    @FunctionalInterface
    interface Provider { Model resolve(String name); }

    /**
     * The legacy item kinds. {@link Kind#OTHER} carries a protocol item the legacy model has no
     * vocabulary for (reasoning, compaction, tool-search, hosted and programmatic calls); its
     * {@code data} is the exact protocol JSON, so {@code ItemBridge} can hand the typed item back.
     */
    enum Kind { SYSTEM, USER, ASSISTANT, TOOL_CALL, TOOL_RESULT, OTHER }

    record Item(Kind kind, String id, String name, JsonNode data) {
        public Item {
            Objects.requireNonNull(kind);
            if (kind == Kind.TOOL_CALL || kind == Kind.TOOL_RESULT) {
                if (id == null || id.isBlank() || name == null || name.isBlank()) {
                    throw new IllegalArgumentException("Tool items require a call ID and name");
                }
            } else if (id != null || name != null) {
                throw new IllegalArgumentException("Non-tool items cannot have a call ID or name");
            }
            data = copy(data);
        }
        @Override public JsonNode data() { return copy(data); }
        public static Item user(String text) { return new Item(Kind.USER, null, null, Agent.json(text)); }
        public static Item system(String text) { return new Item(Kind.SYSTEM, null, null, Agent.json(text)); }
        public static Item assistant(JsonNode value) { return new Item(Kind.ASSISTANT, null, null, value); }
    }

    /**
     * Controls whether a tool may be called directly by the model or from a Programmatic Tool
     * Calling program. Mirrors {@code ToolAllowedCaller} in {@code utils/toolCallers.ts}; the
     * same vocabulary as {@link io.agenticbox.tools.hosted.ToolAllowedCaller}, but kept nested
     * here because a tool spec is a request-level shape.
     */
    enum ToolAllowedCaller {
        DIRECT("direct"),
        PROGRAMMATIC("programmatic");

        private final String wire;

        ToolAllowedCaller(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        public static ToolAllowedCaller fromWire(String value) {
            for (ToolAllowedCaller caller : values()) {
                if (caller.wire.equals(value)) return caller;
            }
            throw new IllegalArgumentException("Unsupported caller '" + value + "'");
        }
    }

    record ToolSpec(String name, String description, JsonNode inputSchema, boolean strict,
                    boolean deferLoading, JsonNode providerData,
                    List<ToolAllowedCaller> allowedCallers, JsonNode mcpAnnotations) {
        public ToolSpec(String name, String description, JsonNode inputSchema) {
            this(name, description, inputSchema, true, false, null, List.of(), null);
        }
        public ToolSpec {
            if (name == null || !name.matches("[A-Za-z0-9_-]{1,64}")) {
                throw new IllegalArgumentException("Invalid tool or handoff name");
            }
            Objects.requireNonNull(description);
            inputSchema = copy(inputSchema);
            providerData = providerData == null ? null : providerData.deepCopy();
            mcpAnnotations = mcpAnnotations == null ? null : mcpAnnotations.deepCopy();
            allowedCallers = allowedCallers == null ? List.of() : List.copyOf(allowedCallers);
            if (allowedCallers.stream().distinct().count() != allowedCallers.size()) {
                throw new IllegalArgumentException("allowedCallers must not contain duplicates");
            }
        }
        @Override public JsonNode inputSchema() { return copy(inputSchema); }
        @Override public JsonNode providerData() {
            return providerData == null ? null : providerData.deepCopy();
        }
        @Override public JsonNode mcpAnnotations() {
            return mcpAnnotations == null ? null : mcpAnnotations.deepCopy();
        }

        public static Builder builder(String name, String description, JsonNode inputSchema) {
            return new Builder(name, description, inputSchema);
        }

        public static final class Builder {
            private final String name;
            private final String description;
            private final JsonNode inputSchema;
            private boolean strict = true;
            private boolean deferLoading;
            private JsonNode providerData;
            private List<ToolAllowedCaller> allowedCallers = List.of();
            private JsonNode mcpAnnotations;

            private Builder(String name, String description, JsonNode inputSchema) {
                this.name = name;
                this.description = description;
                this.inputSchema = inputSchema;
            }
            public Builder strict(boolean value) { strict = value; return this; }
            public Builder deferLoading(boolean value) { deferLoading = value; return this; }
            public Builder providerData(JsonNode value) { providerData = value; return this; }
            public Builder allowedCallers(List<ToolAllowedCaller> value) {
                allowedCallers = value == null ? List.of() : List.copyOf(value);
                return this;
            }
            public Builder mcpAnnotations(JsonNode value) { mcpAnnotations = value; return this; }
            public ToolSpec build() {
                return new ToolSpec(name, description, inputSchema, strict, deferLoading,
                        providerData, allowedCallers, mcpAnnotations);
            }
        }
    }

    record Request(String agent, String instructions, List<Item> history, List<ToolSpec> tools,
                   JsonNode outputSchema, JsonNode settings, Cancellation cancellation,
                   String previousResponseId, String conversationId,
                   io.agenticbox.model.ModelTracing tracing, io.agenticbox.model.Prompt prompt,
                   io.agenticbox.runner.ToolNameCollisionPolicy toolNameCollisionPolicy) {
        public Request(String agent, String instructions, List<Item> history, List<ToolSpec> tools,
                       JsonNode outputSchema, JsonNode settings, Cancellation cancellation) {
            this(agent, instructions, history, tools, outputSchema, settings, cancellation, null, null);
        }
        public Request(String agent, String instructions, List<Item> history, List<ToolSpec> tools,
                       JsonNode outputSchema, JsonNode settings, Cancellation cancellation,
                       String previousResponseId, String conversationId) {
            this(agent, instructions, history, tools, outputSchema, settings, cancellation,
                    previousResponseId, conversationId, io.agenticbox.model.ModelTracing.DISABLED, null);
        }
        /** A request whose tool name collisions are reported rather than rejected. */
        public Request(String agent, String instructions, List<Item> history, List<ToolSpec> tools,
                       JsonNode outputSchema, JsonNode settings, Cancellation cancellation,
                       String previousResponseId, String conversationId,
                       io.agenticbox.model.ModelTracing tracing, io.agenticbox.model.Prompt prompt) {
            this(agent, instructions, history, tools, outputSchema, settings, cancellation,
                    previousResponseId, conversationId, tracing, prompt,
                    io.agenticbox.runner.ToolNameCollisionPolicy.DEFAULT);
        }
        public Request {
            history = List.copyOf(history);
            tools = List.copyOf(tools);
            outputSchema = copy(outputSchema);
            settings = copy(settings);
            Objects.requireNonNull(cancellation);
            tracing = tracing == null ? io.agenticbox.model.ModelTracing.DISABLED : tracing;
            toolNameCollisionPolicy = toolNameCollisionPolicy == null
                    ? io.agenticbox.runner.ToolNameCollisionPolicy.DEFAULT : toolNameCollisionPolicy;
        }
        @Override public JsonNode outputSchema() { return copy(outputSchema); }
        @Override public JsonNode settings() { return copy(settings); }
    }

    record Usage(long requests, long inputTokens, long outputTokens, Long totalTokens,
                 List<Map<String, Long>> inputTokensDetails, List<Map<String, Long>> outputTokensDetails,
                 List<RequestUsage> requestUsageEntries) {
        public static final Usage ZERO = new Usage(0, 0, 0);
        public Usage(long requests, long inputTokens, long outputTokens) {
            this(requests, inputTokens, outputTokens, null, List.of(), List.of(), List.of());
        }
        public Usage {
            if (requests < 0 || inputTokens < 0 || outputTokens < 0) throw new IllegalArgumentException("Negative usage");
            if (totalTokens == null) totalTokens = Math.addExact(inputTokens, outputTokens);
            if (totalTokens < 0) throw new IllegalArgumentException("Negative usage");
            inputTokensDetails = copyDetails(inputTokensDetails);
            outputTokensDetails = copyDetails(outputTokensDetails);
            requestUsageEntries = requestUsageEntries == null ? List.of() : List.copyOf(requestUsageEntries);
        }
        public static Usage of(RequestUsage request) {
            return new Usage(1, request.inputTokens(), request.outputTokens(), request.totalTokens(),
                    List.of(request.inputTokensDetails()), List.of(request.outputTokensDetails()), List.of(request));
        }
        public Usage plus(Usage other) {
            Objects.requireNonNull(other, "other");
            Usage normalized = other.withRequestUsageEntryIfAbsent(null, false);
            return new Usage(Math.addExact(requests, normalized.requests),
                    Math.addExact(inputTokens, normalized.inputTokens),
                    Math.addExact(outputTokens, normalized.outputTokens),
                    Math.addExact(totalTokens, normalized.totalTokens),
                    concat(inputTokensDetails, normalized.inputTokensDetails),
                    concat(outputTokensDetails, normalized.outputTokensDetails),
                    concat(requestUsageEntries, normalized.requestUsageEntries));
        }

        /**
         * Reconstructs a {@code Usage} from a JSON-compatible wire value, mirroring the TypeScript
         * {@code Usage.fromJSON}. Accepts camelCase ({@code inputTokens}) and snake_case
         * ({@code input_tokens}) keys for the token counters, detail maps, and request entries;
         * {@code requests} defaults to 1, {@code totalTokens} defaults to
         * {@code inputTokens + outputTokens}, and details may be a single object or an array of
         * objects (each object yields one detail map). Missing/JSON-null token fields are treated as
         * zero. Negative counts and malformed non-numeric values raise {@link IllegalArgumentException}.
         */
        public static Usage fromJson(JsonNode node) {
            if (node == null || node.isNull()) {
                return new Usage(0, 0, 0);
            }
            if (!node.isObject()) {
                throw new IllegalArgumentException("Usage must be a JSON object");
            }
            long requests = RequestUsage.longField(node, 1, "requests");
            long input = RequestUsage.longField(node, 0, "inputTokens", "input_tokens");
            long output = RequestUsage.longField(node, 0, "outputTokens", "output_tokens");
            Long total = RequestUsage.optionalLongField(node, "totalTokens", "total_tokens");
            List<Map<String, Long>> inputDetails = RequestUsage.detailList(
                    RequestUsage.field(node, "inputTokensDetails", "input_tokens_details"));
            List<Map<String, Long>> outputDetails = RequestUsage.detailList(
                    RequestUsage.field(node, "outputTokensDetails", "output_tokens_details"));
            List<RequestUsage> entries = RequestUsage.requestEntries(node);
            return new Usage(requests, input, output, total, inputDetails, outputDetails, entries);
        }

        /** TypeScript-compatible alias for {@link #fromJson(JsonNode)}. */
        public static Usage fromJSON(JsonNode node) {
            return fromJson(node);
        }

        /**
         * Mirrors {@code Usage.add}: a single request with tokens but no explicit per-request
         * entries contributes one entry synthesized from its aggregate counters. When the runner
         * is accounting for failed attempts it also materializes zero-token entries.
         */
        Usage withRequestUsageEntryIfAbsent(String endpoint, boolean includeZero) {
            if (!requestUsageEntries.isEmpty()) return this;
            if (!includeZero && (requests != 1 || totalTokens <= 0)) return this;
            var inputDetails = inputTokensDetails.isEmpty() ? Map.<String, Long>of() : inputTokensDetails.get(0);
            var outputDetails = outputTokensDetails.isEmpty() ? Map.<String, Long>of() : outputTokensDetails.get(0);
            var entry = new RequestUsage(inputTokens, outputTokens, totalTokens,
                    inputDetails, outputDetails, endpoint);
            return new Usage(requests, inputTokens, outputTokens, totalTokens,
                    inputTokensDetails, outputTokensDetails, List.of(entry));
        }

        private static List<Map<String, Long>> copyDetails(List<Map<String, Long>> details) {
            return details == null ? List.of() : details.stream().map(RequestUsage::copyDetails).toList();
        }
        private static <T> List<T> concat(List<T> first, List<T> second) {
            return java.util.stream.Stream.concat(first.stream(), second.stream()).toList();
        }
    }

    record Response(List<Item> items, Usage usage, String responseId, String requestId,
                    JsonNode providerData, JsonNode rawUsage) {
        public Response(List<Item> items, Usage usage) {
            this(items, usage, null, null, null, null);
        }
        public Response {
            items = List.copyOf(items);
            Objects.requireNonNull(usage);
            providerData = copy(providerData);
            rawUsage = copy(rawUsage);
            if (items.stream().anyMatch(i -> i.kind() != Kind.ASSISTANT && i.kind() != Kind.TOOL_CALL
                    && i.kind() != Kind.OTHER)) {
                throw new IllegalArgumentException(
                        "Model responses may only contain assistant items, tool calls and protocol items");
            }
        }
        @Override public JsonNode providerData() { return copy(providerData); }
        @Override public JsonNode rawUsage() { return copy(rawUsage); }
        public static Response of(Item... items) { return new Response(List.of(items), new Usage(1, 0, 0)); }
        public static Response text(String text) { return of(Item.assistant(Agent.json(text))); }
        public static Item call(String id, String name, JsonNode arguments) {
            return new Item(Kind.TOOL_CALL, id, name, arguments);
        }
    }

    /** Optional native event-stream capability; legacy models remain source compatible. */
    interface Streaming extends Model {
        Iterable<io.agenticbox.model.StreamEvent> getStreamedResponse(Request request) throws Exception;
    }

    static JsonNode copy(JsonNode value) { return value == null ? NullNode.instance : value.deepCopy(); }
}
