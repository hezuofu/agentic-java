package io.agenticbox.serialization;

import io.agenticbox.Model;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Wire shape of one tool definition in a model request, mirroring {@code SerializedTool} and its
 * five variants in {@code model.ts}.
 *
 * <p>TypeScript derives these from the live tool objects so the request carries the fields the
 * provider needs and nothing else. The Java request currently carries only function tools, so
 * this type exists for the adapters that need to write hosted definitions: each variant can be
 * built from the corresponding tool object and rendered with {@link #toJson()}, and
 * {@link #parse(JsonNode)} reads a definition back.</p>
 */
public sealed interface SerializedTool
        permits SerializedTool.Function, SerializedTool.Computer, SerializedTool.Shell,
                SerializedTool.ApplyPatch, SerializedTool.Hosted {

    String TYPE_FUNCTION = "function";
    String TYPE_COMPUTER = "computer";
    String TYPE_SHELL = "shell";
    String TYPE_APPLY_PATCH = "apply_patch";

    /** The discriminator sent to the provider. */
    String type();

    /** The tool name the model calls. */
    String name();

    JsonNode toJson();

    /**
     * Reads a definition. Unknown {@code type} values become a {@link Hosted} definition, since
     * the hosted branch of the TypeScript union is open over provider tool types.
     */
    static SerializedTool parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Serialized tool must be a JSON object.");
        }
        var type = requireText(node, "type");
        var name = requireText(node, "name");
        return switch (type) {
            case TYPE_FUNCTION -> Function.fromJson(node);
            case TYPE_COMPUTER -> Computer.fromJson(node);
            case TYPE_SHELL -> Shell.fromJson(node);
            case TYPE_APPLY_PATCH -> ApplyPatch.fromJson(node);
            default -> Hosted.fromJson(node, type, name);
        };
    }

    /** A function tool. */
    record Function(String type, String name, String description, JsonNode parameters,
                    boolean strict, Boolean deferLoading, JsonNode providerData,
                    List<Model.ToolAllowedCaller> allowedCallers, JsonNode outputSchema, String namespace,
                    String namespaceDescription) implements SerializedTool {

        public Function {
            Objects.requireNonNull(name, "name");
            allowedCallers = allowedCallers == null ? null : List.copyOf(allowedCallers);
        }

        /** Builds the definition from a resolved tool spec plus the tool's output schema. */
        public static Function of(Model.ToolSpec spec, JsonNode outputSchema, String namespace,
                                  String namespaceDescription) {
            Objects.requireNonNull(spec, "spec");
            return new Function(TYPE_FUNCTION, spec.name(), spec.description(), spec.inputSchema(),
                    spec.strict(), spec.deferLoading() ? Boolean.TRUE : null, spec.providerData(),
                    spec.allowedCallers() == null || spec.allowedCallers().isEmpty()
                            ? null : spec.allowedCallers(),
                    outputSchema, namespace, namespaceDescription);
        }

        public static Function of(Model.ToolSpec spec, JsonNode outputSchema) {
            return of(spec, outputSchema, null, null);
        }

        static Function fromJson(JsonNode node) {
            return new Function(TYPE_FUNCTION, requireText(node, "name"), text(node, "description"),
                    field(node, "parameters"), node.path("strict").asBoolean(false),
                    node.has("deferLoading") ? node.get("deferLoading").booleanValue() : null,
                    field(node, "providerData"), callers(node), field(node, "outputSchema"),
                    text(node, "namespace"), text(node, "namespaceDescription"));
        }

        @Override
        public JsonNode toJson() {
            var out = base(TYPE_FUNCTION, name);
            if (description != null) out.put("description", description);
            if (parameters != null) out.set("parameters", parameters);
            out.put("strict", strict);
            if (deferLoading != null) out.put("deferLoading", deferLoading);
            if (providerData != null) out.set("providerData", providerData);
            if (allowedCallers != null) out.set("allowedCallers", callerArray(allowedCallers));
            if (outputSchema != null && !outputSchema.isNull()) out.set("outputSchema", outputSchema);
            if (namespace != null) out.put("namespace", namespace);
            if (namespaceDescription != null) out.put("namespaceDescription", namespaceDescription);
            return out;
        }
    }

    /** A hosted computer-use tool. */
    record Computer(String type, String name, String environment, JsonNode dimensions)
            implements SerializedTool {

        public Computer {
            Objects.requireNonNull(name, "name");
        }

        /**
         * Builds the definition from the tool and the computer it will drive. The provider is
         * resolved by the caller because Java's provider is a per-run factory, not a value.
         */
        public static Computer of(io.agenticbox.tools.hosted.ComputerTool tool,
                                  io.agenticbox.tools.hosted.Computer computer) {
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(computer, "computer");
            var environment = computer.environment() == null
                    ? null : computer.environment().name().toLowerCase(java.util.Locale.ROOT);
            JsonNode dimensions = null;
            if (computer.dimensions() != null) {
                dimensions = JSON.createArrayNode()
                        .add(computer.dimensions().width())
                        .add(computer.dimensions().height());
            }
            return new Computer(TYPE_COMPUTER, tool.name(), environment, dimensions);
        }

        /** Builds the definition without display metadata. */
        public static Computer of(io.agenticbox.tools.hosted.ComputerTool tool) {
            Objects.requireNonNull(tool, "tool");
            return new Computer(TYPE_COMPUTER, tool.name(), null, null);
        }

        static Computer fromJson(JsonNode node) {
            var environment = text(node, "environment");
            var dimensions = field(node, "dimensions");
            return new Computer(TYPE_COMPUTER, requireText(node, "name"), environment, dimensions);
        }

        @Override
        public JsonNode toJson() {
            var out = base(TYPE_COMPUTER, name);
            if (environment != null) out.put("environment", environment);
            if (dimensions != null) out.set("dimensions", dimensions);
            return out;
        }
    }

    /** A hosted shell tool. */
    record Shell(String type, String name, JsonNode environment, List<Model.ToolAllowedCaller> allowedCallers)
            implements SerializedTool {

        public Shell {
            Objects.requireNonNull(name, "name");
            allowedCallers = allowedCallers == null ? null : List.copyOf(allowedCallers);
        }

        /**
         * Builds the definition from the tool. The environment goes out exactly as the reference
         * copies it — see {@link ShellToolEnvironmentJson} for the field names and for the two
         * optional shapes the JVM cannot distinguish from absent.
         */
        public static Shell of(io.agenticbox.tools.hosted.ShellTool tool) {
            Objects.requireNonNull(tool, "tool");
            return new Shell(TYPE_SHELL, tool.name(),
                    ShellToolEnvironmentJson.toJsonOrNull(tool.environment()),
                    tool.allowedCallers() == null || tool.allowedCallers().isEmpty()
                            ? null : mapCallers(tool.allowedCallers()));
        }

        static Shell fromJson(JsonNode node) {
            return new Shell(TYPE_SHELL, requireText(node, "name"), field(node, "environment"),
                    callers(node));
        }

        @Override
        public JsonNode toJson() {
            var out = base(TYPE_SHELL, name);
            if (environment != null) out.set("environment", environment);
            if (allowedCallers != null) out.set("allowedCallers", callerArray(allowedCallers));
            return out;
        }
    }

    /** A hosted apply-patch tool. */
    record ApplyPatch(String type, String name, List<Model.ToolAllowedCaller> allowedCallers)
            implements SerializedTool {

        public ApplyPatch {
            Objects.requireNonNull(name, "name");
            allowedCallers = allowedCallers == null ? null : List.copyOf(allowedCallers);
        }

        public static ApplyPatch of(io.agenticbox.tools.hosted.ApplyPatchTool tool) {
            Objects.requireNonNull(tool, "tool");
            return new ApplyPatch(TYPE_APPLY_PATCH, tool.name(),
                    tool.allowedCallers() == null || tool.allowedCallers().isEmpty()
                            ? null : mapCallers(tool.allowedCallers()));
        }

        static ApplyPatch fromJson(JsonNode node) {
            return new ApplyPatch(TYPE_APPLY_PATCH, requireText(node, "name"), callers(node));
        }

        @Override
        public JsonNode toJson() {
            var out = base(TYPE_APPLY_PATCH, name);
            if (allowedCallers != null) out.set("allowedCallers", callerArray(allowedCallers));
            return out;
        }
    }

    /** Any other hosted tool type, including MCP server tools this library does not model. */
    record Hosted(String type, String name, JsonNode providerData) implements SerializedTool {

        public Hosted {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(name, "name");
        }

        static Hosted fromJson(JsonNode node, String type, String name) {
            return new Hosted(type, name, field(node, "providerData"));
        }

        @Override
        public JsonNode toJson() {
            var out = base(type, name);
            if (providerData != null) out.set("providerData", providerData);
            return out;
        }
    }

    ObjectMapper JSON = new ObjectMapper();

    private static ObjectNode base(String type, String name) {
        var node = JSON.createObjectNode();
        node.put("type", type);
        node.put("name", name);
        return node;
    }

    private static String requireText(JsonNode node, String key) {
        var value = node.get(key);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) {
            throw new IllegalArgumentException("Serialized tool requires a string " + key + ".");
        }
        return value.textValue();
    }

    private static String text(JsonNode node, String key) {
        var value = node.get(key);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private static JsonNode field(JsonNode node, String key) {
        var value = node.get(key);
        return value == null || value.isNull() ? null : value;
    }

    private static List<Model.ToolAllowedCaller> callers(JsonNode node) {
        var value = node.get("allowedCallers");
        if (value == null || value.isNull()) return null;
        if (!value.isArray()) {
            throw new IllegalArgumentException("Serialized tool allowedCallers must be an array.");
        }
        List<Model.ToolAllowedCaller> callers = new ArrayList<>(value.size());
        for (JsonNode caller : value) {
            if (!caller.isTextual()) {
                throw new IllegalArgumentException(
                        "Serialized tool allowedCallers must contain strings.");
            }
            callers.add(Model.ToolAllowedCaller.fromWire(caller.textValue()));
        }
        return callers;
    }

    private static List<Model.ToolAllowedCaller> mapCallers(
            List<io.agenticbox.tools.hosted.ToolAllowedCaller> callers) {
        List<Model.ToolAllowedCaller> mapped = new ArrayList<>(callers.size());
        for (var caller : callers) {
            mapped.add(Model.ToolAllowedCaller.fromWire(caller.wireValue()));
        }
        return mapped;
    }

    private static ArrayNode callerArray(List<Model.ToolAllowedCaller> values) {
        var node = JSON.createArrayNode();
        values.forEach(caller -> node.add(caller.wireValue()));
        return node;
    }
}
