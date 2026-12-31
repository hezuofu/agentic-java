package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Wrappers for the two loosely-typed tool-search payloads in
 * {@code src/types/protocol.ts}: {@code ToolSearchCallArguments} ({@code z.unknown()}) and
 * {@code ToolSearchOutputTool} ({@code z.record(z.string(), z.any())}).
 *
 * <p>The TypeScript side keeps both opaque and replays them verbatim so stateless
 * continuation stays lossless. The Java port keeps the raw {@link JsonNode} for the same
 * reason and only adds read helpers for the fields the runner actually inspects: hosted tool
 * search sends {@code { paths, query }}, and a tool reference carries
 * {@code functionName}/{@code namespace}.</p>
 */
public final class ToolSearchPayloads {
    private ToolSearchPayloads() {}

    /** Mirrors {@code ToolSearchCallArguments}: provider-defined, never validated up front. */
    public record CallArguments(JsonNode raw) {
        public CallArguments {
            raw = raw == null ? NullNode.getInstance() : raw.deepCopy();
        }

        public static CallArguments of(JsonNode raw) {
            return new CallArguments(raw);
        }

        public JsonNode toJson() {
            return raw.deepCopy();
        }

        /** The hosted-tool-search {@code query}, or {@code null} when absent. */
        public String query() {
            return JsonSupport.text(raw, "query");
        }

        /** The hosted-tool-search {@code paths}, or an empty list when absent. */
        public List<String> paths() {
            JsonNode node = raw.get("paths");
            if (node == null || !node.isArray()) {
                return List.of();
            }
            List<String> paths = new ArrayList<>();
            for (JsonNode entry : node) {
                if (entry.isTextual()) {
                    paths.add(entry.asText());
                }
            }
            return List.copyOf(paths);
        }
    }

    /** Mirrors {@code ToolSearchOutputTool}: a tool reference or a concrete tool definition. */
    public record OutputTool(JsonNode raw) {
        public OutputTool {
            Objects.requireNonNull(raw, "raw");
            if (!raw.isObject()) {
                throw new IllegalArgumentException("Tool search output tool must be an object.");
            }
            raw = raw.deepCopy();
        }

        public static OutputTool of(JsonNode raw) {
            return new OutputTool(raw);
        }

        /** Reads the {@code tools} array of a tool-search output item. */
        public static List<OutputTool> listOf(JsonNode tools) {
            if (tools == null || !tools.isArray()) {
                return List.of();
            }
            List<OutputTool> result = new ArrayList<>();
            for (JsonNode entry : tools) {
                if (entry != null && entry.isObject()) {
                    result.add(new OutputTool(entry));
                }
            }
            return List.copyOf(result);
        }

        public JsonNode toJson() {
            return raw.deepCopy();
        }

        /** {@code "tool_reference"} for references, otherwise the definition's own {@code type}. */
        public String type() {
            return JsonSupport.text(raw, "type");
        }

        public boolean isToolReference() {
            return "tool_reference".equals(type());
        }

        public String functionName() {
            return JsonSupport.text(raw, "functionName");
        }

        public String namespace() {
            return JsonSupport.text(raw, "namespace");
        }
    }

    /** Small null-safe reader shared by the payload records. */
    private static final class JsonSupport {
        private JsonSupport() {}

        static String text(JsonNode node, String field) {
            JsonNode value = node == null ? null : node.get(field);
            return value != null && value.isTextual() && !value.asText().isEmpty() ? value.asText() : null;
        }
    }
}
