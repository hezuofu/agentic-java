package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/**
 * Discriminated union of span payloads mirroring {@code SpanData} and every
 * {@code *SpanData} type in {@code packages/agentic/src/tracing/spans.ts}.
 *
 * <p>Field names intentionally match the TypeScript snake_case names so JSON
 * serialization is wire-compatible.</p>
 */
public sealed interface SpanData permits SpanData.AgentSpanData, SpanData.TaskSpanData,
        SpanData.TurnSpanData, SpanData.FunctionSpanData, SpanData.GenerationSpanData,
        SpanData.ResponseSpanData, SpanData.HandoffSpanData, SpanData.CustomSpanData,
        SpanData.GuardrailSpanData, SpanData.TranscriptionSpanData, SpanData.SpeechSpanData,
        SpanData.SpeechGroupSpanData, SpanData.MCPListToolsSpanData {

    String type();

    /** Serializes this span payload as the {@code span_data} JSON object. */
    ObjectNode toJson();

    // ------------------------------------------------------------------
    // Usage payloads
    // ------------------------------------------------------------------

    /** Mirrors {@code TurnUsageData}. */
    record TurnUsageData(long input_tokens, long output_tokens,
                         long cached_input_tokens, long cache_write_input_tokens) {
        public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("input_tokens", input_tokens);
            node.put("output_tokens", output_tokens);
            node.put("cached_input_tokens", cached_input_tokens);
            node.put("cache_write_input_tokens", cache_write_input_tokens);
            return node;
        }
    }

    /** Mirrors {@code TaskUsageData} (turn usage plus request/total counters). */
    record TaskUsageData(long input_tokens, long output_tokens,
                         long cached_input_tokens, long cache_write_input_tokens,
                         long requests, long total_tokens) {
        public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("input_tokens", input_tokens);
            node.put("output_tokens", output_tokens);
            node.put("cached_input_tokens", cached_input_tokens);
            node.put("cache_write_input_tokens", cache_write_input_tokens);
            node.put("requests", requests);
            node.put("total_tokens", total_tokens);
            return node;
        }
    }

    /** Audio payload shared by transcription/speech spans. */
    record AudioData(String data, String format) {
        public AudioData {
            if (data == null) {
                throw new IllegalArgumentException("audio data is required");
            }
        }

        public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("data", data);
            if (format != null) {
                node.put("format", format);
            }
            return node;
        }
    }

    // ------------------------------------------------------------------
    // Span payloads
    // ------------------------------------------------------------------

    /**
     * Mirrors {@code AgentSpanData}. Deliberately mutable: the run loop refreshes
     * {@code handoffs}/{@code tools} on an already started agent span when the
     * agent's tool or handoff set changes, which the reference does in place.
     */
    final class AgentSpanData implements SpanData {
        private final String name;
        private List<String> handoffs;
        private List<String> tools;
        private final String output_type;

    public AgentSpanData(String name, List<String> handoffs, List<String> tools, String output_type) {
            this.name = name;
            this.handoffs = handoffs;
            this.tools = tools;
            this.output_type = output_type;
        }

        public String name() { return name; }

        public List<String> handoffs() { return handoffs; }

        public List<String> tools() { return tools; }

        public String output_type() { return output_type; }

        /** Replaces the exported handoff names; the reference assigns this field directly. */
        public void handoffs(List<String> value) { this.handoffs = value; }

        /** Replaces the exported tool names; the reference assigns this field directly. */
        public void tools(List<String> value) { this.tools = value; }

        @Override public String type() { return "agent"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "agent");
            node.put("name", name);
            TracingJson.putIfNotNull(node, "handoffs", handoffs == null ? null : TracingJson.tree(handoffs));
            TracingJson.putIfNotNull(node, "tools", tools == null ? null : TracingJson.tree(tools));
            TracingJson.putIfNotNull(node, "output_type", output_type == null ? null : TracingJson.tree(output_type));
            return node;
        }
    }

    /**
     * Mirrors {@code TaskSpanData}. Mutable so {@code finishRunnerSpan} can attach
     * the usage the runner accumulated while the span was open.
     */
    final class TaskSpanData implements SpanData {
        private final String name;
        private TaskUsageData usage;

    public TaskSpanData(String name, TaskUsageData usage) {
            this.name = name;
            this.usage = usage;
        }

        public String name() { return name; }

        public TaskUsageData usage() { return usage; }

        public void usage(TaskUsageData value) { this.usage = value; }

        @Override public String type() { return "task"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "task");
            node.put("name", name);
            TracingJson.putIfNotNull(node, "usage", usage == null ? null : usage.toJson());
            return node;
        }
    }

    /**
     * Mirrors {@code TurnSpanData}. Mutable so {@code finishRunnerSpan} can attach
     * the usage the runner accumulated while the turn was open.
     */
    final class TurnSpanData implements SpanData {
        private final int turn;
        private final String agent_name;
        private TurnUsageData usage;

    public TurnSpanData(int turn, String agent_name, TurnUsageData usage) {
            this.turn = turn;
            this.agent_name = agent_name;
            this.usage = usage;
        }

        public int turn() { return turn; }

        public String agent_name() { return agent_name; }

        public TurnUsageData usage() { return usage; }

        public void usage(TurnUsageData value) { this.usage = value; }

        @Override public String type() { return "turn"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "turn");
            node.put("turn", turn);
            node.put("agent_name", agent_name);
            TracingJson.putIfNotNull(node, "usage", usage == null ? null : usage.toJson());
            return node;
        }
    }

    /**
     * Mirrors {@code FunctionSpanData}. Mutable because the runner only learns the tool's input
     * and output while the span is open, and the reference assigns both fields in place.
     */
    final class FunctionSpanData implements SpanData {
        private final String name;
        private String input;
        private String output;
        private String mcp_data;

        public FunctionSpanData(String name, String input, String output, String mcp_data) {
            this.name = name;
            this.input = input;
            this.output = output;
            this.mcp_data = mcp_data;
        }

        public String name() { return name; }

        public String input() { return input; }

        public String output() { return output; }

        public String mcp_data() { return mcp_data; }

        /** Records the arguments the model sent, once sensitive tool data is allowed through. */
        public void input(String value) { this.input = value; }

        /** Records what the tool returned, once sensitive tool data is allowed through. */
        public void output(String value) { this.output = value; }

        /**
         * Records the MCP provenance as JSON text. The reference assigns an object here even
         * though its declared type is a string, so the serializer re-parses stored text and
         * emits an object; plain server names still emit as strings.
         */
        public void mcp_data(String value) { this.mcp_data = value; }

        /** Parses {@code text} as JSON when it is an object or array, otherwise keeps it as text. */
        private static JsonNode jsonOrText(String text) {
            String trimmed = text.trim();
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                try {
                    return TracingJson.MAPPER.readTree(trimmed);
                } catch (Exception ignored) {
                    // Not valid JSON after all; fall through to the textual form.
                }
            }
            return TracingJson.MAPPER.getNodeFactory().textNode(text);
        }

        @Override public String type() { return "function"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "function");
            node.put("name", name);
            node.put("input", input);
            node.put("output", output);
            TracingJson.putIfNotNull(node, "mcp_data", mcp_data == null ? null : jsonOrText(mcp_data));
            return node;
        }
    }

    /** Mirrors {@code GenerationSpanData}. Usage is intentionally flexible (JSON object). */
    record GenerationSpanData(List<JsonNode> input, List<JsonNode> output, List<JsonNode> tools,
                              String model, JsonNode model_config, JsonNode usage)
            implements SpanData {
        @Override public String type() { return "generation"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "generation");
            TracingJson.putIfNotNull(node, "input", input == null ? null : TracingJson.tree(input));
            TracingJson.putIfNotNull(node, "output", output == null ? null : TracingJson.tree(output));
            TracingJson.putIfNotNull(node, "tools", tools == null ? null : TracingJson.tree(tools));
            TracingJson.putIfNotNull(node, "model", model == null ? null : TracingJson.tree(model));
            TracingJson.putIfNotNull(node, "model_config", model_config);
            TracingJson.putIfNotNull(node, "usage", usage);
            return node;
        }
    }

    /** Mirrors {@code ResponseSpanData}. Private fields (underscore prefix) are removed on export. */
    record ResponseSpanData(String response_id, JsonNode _input, JsonNode _response)
            implements SpanData {
        @Override public String type() { return "response"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "response");
            TracingJson.putIfNotNull(node, "response_id", response_id == null ? null : TracingJson.tree(response_id));
            TracingJson.putIfNotNull(node, "_input", _input);
            TracingJson.putIfNotNull(node, "_response", _response);
            return node;
        }
    }

    /** Mirrors {@code HandoffSpanData}. */
    record HandoffSpanData(String from_agent, String to_agent) implements SpanData {
        @Override public String type() { return "handoff"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "handoff");
            TracingJson.putIfNotNull(node, "from_agent", from_agent == null ? null : TracingJson.tree(from_agent));
            TracingJson.putIfNotNull(node, "to_agent", to_agent == null ? null : TracingJson.tree(to_agent));
            return node;
        }
    }

    /** Mirrors {@code CustomSpanData}. */
    record CustomSpanData(String name, JsonNode data) implements SpanData {
        @Override public String type() { return "custom"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "custom");
            node.put("name", name);
            node.set("data", data == null ? TracingJson.obj() : data.deepCopy());
            return node;
        }
    }

    /** Mirrors {@code GuardrailSpanData}. */
    record GuardrailSpanData(String name, boolean triggered) implements SpanData {
        @Override public String type() { return "guardrail"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "guardrail");
            node.put("name", name);
            node.put("triggered", triggered);
            return node;
        }
    }

    /** Mirrors {@code TranscriptionSpanData}. */
    record TranscriptionSpanData(AudioData input, String output, String model, JsonNode model_config)
            implements SpanData {
        @Override public String type() { return "transcription"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "transcription");
            node.set("input", input == null ? TracingJson.obj() : input.toJson());
            TracingJson.putIfNotNull(node, "output", output == null ? null : TracingJson.tree(output));
            TracingJson.putIfNotNull(node, "model", model == null ? null : TracingJson.tree(model));
            TracingJson.putIfNotNull(node, "model_config", model_config);
            return node;
        }
    }

    /** Mirrors {@code SpeechSpanData}. */
    record SpeechSpanData(String input, AudioData output, String model, JsonNode model_config)
            implements SpanData {
        @Override public String type() { return "speech"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "speech");
            TracingJson.putIfNotNull(node, "input", input == null ? null : TracingJson.tree(input));
            node.set("output", output == null ? TracingJson.obj() : output.toJson());
            TracingJson.putIfNotNull(node, "model", model == null ? null : TracingJson.tree(model));
            TracingJson.putIfNotNull(node, "model_config", model_config);
            return node;
        }
    }

    /** Mirrors {@code SpeechGroupSpanData}. */
    record SpeechGroupSpanData(String input) implements SpanData {
        @Override public String type() { return "speech_group"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "speech_group");
            TracingJson.putIfNotNull(node, "input", input == null ? null : TracingJson.tree(input));
            return node;
        }
    }

    /** Mirrors {@code MCPListToolsSpanData}. */
    record MCPListToolsSpanData(String server, List<String> result) implements SpanData {
        @Override public String type() { return "mcp_tools"; }

        @Override public ObjectNode toJson() {
            ObjectNode node = TracingJson.obj();
            node.put("type", "mcp_tools");
            TracingJson.putIfNotNull(node, "server", server == null ? null : TracingJson.tree(server));
            TracingJson.putIfNotNull(node, "result", result == null ? null : TracingJson.tree(result));
            return node;
        }
    }

    /** Convenience: build a free-form usage object used by {@code GenerationSpanData}. */
    static JsonNode usageOf(Map<String, JsonNode> fields) {
        ObjectNode node = TracingJson.obj();
        if (fields != null) {
            fields.forEach(node::set);
        }
        return node;
    }
}
