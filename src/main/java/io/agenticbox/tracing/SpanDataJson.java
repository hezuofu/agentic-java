package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/**
 * Serializes {@link SpanData} into the exported {@code span_data} JSON shape,
 * mirroring {@code serializeSpanData}/{@code serializeRunnerUsage} in
 * {@code packages/agentic/src/tracing/spans.ts}.
 *
 * <p>Runner-created {@code task}/{@code turn} spans are flattened into
 * {@code custom} spans carrying an {@code sdk_span_type} marker so third-party
 * exporters that do not understand the runner hierarchy can still ingest them.</p>
 */
public final class SpanDataJson {
    private SpanDataJson() {}

    public static ObjectNode serialize(SpanData data) {
        if (data instanceof SpanData.TaskSpanData task) {
            ObjectNode inner = TracingJson.obj();
            inner.put("sdk_span_type", "task");
            inner.put("name", task.name());
            TracingJson.putIfNotNull(inner, "usage", task.usage() == null ? null : task.usage().toJson());
            ObjectNode custom = TracingJson.obj();
            custom.put("type", "custom");
            custom.put("name", "task");
            custom.set("data", inner);
            return custom;
        }
        if (data instanceof SpanData.TurnSpanData turn) {
            ObjectNode inner = TracingJson.obj();
            inner.put("sdk_span_type", "turn");
            inner.put("turn", turn.turn());
            inner.put("agent_name", turn.agent_name());
            TracingJson.putIfNotNull(inner, "usage", turn.usage() == null ? null : turn.usage().toJson());
            ObjectNode custom = TracingJson.obj();
            custom.put("type", "custom");
            custom.put("name", "turn");
            custom.set("data", inner);
            return custom;
        }
        return data.toJson();
    }

    /**
     * Rebuilds a span payload from its exported {@code span_data} form: the inverse of
     * {@link #serialize}. Runner task/turn spans come back as the runner types even though
     * they travel as {@code custom} spans, so a checkpoint can restore them losslessly.
     */
    public static SpanData parse(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("span_data must be an object");
        }
        String type = node.path("type").asText("");
        return switch (type) {
            case "agent" -> new SpanData.AgentSpanData(text(node, "name"),
                    texts(node.get("handoffs")), texts(node.get("tools")),
                    nullableText(node, "output_type"));
            case "task" -> new SpanData.TaskSpanData(text(node, "name"), taskUsage(node.get("usage")));
            case "turn" -> new SpanData.TurnSpanData(node.path("turn").asInt(),
                    text(node, "agent_name"), turnUsage(node.get("usage")));
            case "function" -> new SpanData.FunctionSpanData(text(node, "name"),
                    nullableText(node, "input"), nullableText(node, "output"),
                    objectOrText(node.get("mcp_data")));
            case "generation" -> new SpanData.GenerationSpanData(nodes(node.get("input")),
                    nodes(node.get("output")), nodes(node.get("tools")),
                    nullableText(node, "model"), node.get("model_config"), node.get("usage"));
            case "response" -> new SpanData.ResponseSpanData(nullableText(node, "response_id"),
                    node.get("_input"), node.get("_response"));
            case "handoff" -> new SpanData.HandoffSpanData(nullableText(node, "from_agent"),
                    nullableText(node, "to_agent"));
            case "custom" -> custom(node);
            case "guardrail" -> new SpanData.GuardrailSpanData(text(node, "name"),
                    node.path("triggered").asBoolean(false));
            case "transcription" -> new SpanData.TranscriptionSpanData(audio(node.get("input")),
                    nullableText(node, "output"), nullableText(node, "model"),
                    node.get("model_config"));
            case "speech" -> new SpanData.SpeechSpanData(nullableText(node, "input"),
                    audio(node.get("output")), nullableText(node, "model"), node.get("model_config"));
            case "speech_group" -> new SpanData.SpeechGroupSpanData(nullableText(node, "input"));
            case "mcp_tools" -> new SpanData.MCPListToolsSpanData(nullableText(node, "server"),
                    texts(node.get("result")));
            default -> throw new IllegalArgumentException("Unknown span_data type: " + type);
        };
    }

    private static SpanData custom(com.fasterxml.jackson.databind.JsonNode node) {
        com.fasterxml.jackson.databind.JsonNode data = node.get("data");
        String sdkType = data != null && data.isObject()
                ? data.path("sdk_span_type").asText("")
                : "";
        if ("task".equals(sdkType)) {
            return new SpanData.TaskSpanData(data.path("name").asText(""),
                    taskUsage(data.get("usage")));
        }
        if ("turn".equals(sdkType)) {
            return new SpanData.TurnSpanData(data.path("turn").asInt(),
                    data.path("agent_name").asText(""), turnUsage(data.get("usage")));
        }
        return new SpanData.CustomSpanData(text(node, "name"), data);
    }

    private static SpanData.TaskUsageData taskUsage(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new SpanData.TaskUsageData(node.path("input_tokens").asLong(),
                node.path("output_tokens").asLong(), node.path("cached_input_tokens").asLong(),
                node.path("cache_write_input_tokens").asLong(), node.path("requests").asLong(),
                node.path("total_tokens").asLong());
    }

    private static SpanData.TurnUsageData turnUsage(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new SpanData.TurnUsageData(node.path("input_tokens").asLong(),
                node.path("output_tokens").asLong(), node.path("cached_input_tokens").asLong(),
                node.path("cache_write_input_tokens").asLong());
    }

    private static SpanData.AudioData audio(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || !node.isObject() || !node.hasNonNull("data")) {
            return null;
        }
        return new SpanData.AudioData(node.get("data").asText(), nullableText(node, "format"));
    }

    private static String text(com.fasterxml.jackson.databind.JsonNode node, String key) {
        com.fasterxml.jackson.databind.JsonNode value = node.get(key);
        return value == null || value.isNull() ? "" : value.asText();
    }

    /** An object-valued field kept as JSON text, so a round trip re-emits the same shape. */
    private static String objectOrText(com.fasterxml.jackson.databind.JsonNode value) {
        if (value == null || value.isNull()) return null;
        return value.isTextual() ? value.textValue() : value.toString();
    }

    private static String nullableText(com.fasterxml.jackson.databind.JsonNode node, String key) {
        com.fasterxml.jackson.databind.JsonNode value = node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static List<String> texts(com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || !node.isArray()) {
            return null;
        }
        List<String> values = new java.util.ArrayList<>();
        node.forEach(value -> values.add(value.asText()));
        return values;
    }

    private static List<com.fasterxml.jackson.databind.JsonNode> nodes(
            com.fasterxml.jackson.databind.JsonNode node) {
        if (node == null || !node.isArray()) {
            return null;
        }
        List<com.fasterxml.jackson.databind.JsonNode> values = new java.util.ArrayList<>();
        node.forEach(values::add);
        return values;
    }
}
