package io.agenticbox.serialization;

import io.agenticbox.Agent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Objects;

/**
 * Wire shape of a handoff, mirroring {@code SerializedHandoff} in {@code model.ts}.
 *
 * <p>The handoff tool is presented to the model as an ordinary function, so only the four fields
 * the provider needs are kept: the tool name, its description, the input schema and whether that
 * schema is strict.</p>
 */
public record SerializedHandoff(String toolName, String toolDescription, JsonNode inputJsonSchema,
                                boolean strictJsonSchema) {

    private static final ObjectMapper JSON = new ObjectMapper();

    public SerializedHandoff {
        Objects.requireNonNull(toolName, "toolName");
    }

    /** Derives the wire shape from a resolved handoff. */
    public static SerializedHandoff of(Agent.Handoff handoff) {
        Objects.requireNonNull(handoff, "handoff");
        var spec = handoff.spec();
        return new SerializedHandoff(spec.name(), spec.description(), spec.inputSchema(),
                spec.strict());
    }

    /** Reads a handoff definition back, as a provider or checkpoint consumer would. */
    public static SerializedHandoff parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Serialized handoff must be a JSON object.");
        }
        var name = node.get("toolName");
        if (name == null || !name.isTextual() || name.textValue().isBlank()) {
            throw new IllegalArgumentException(
                    "Serialized handoff requires a string toolName.");
        }
        var description = node.get("toolDescription");
        var schema = node.get("inputJsonSchema");
        return new SerializedHandoff(name.textValue(),
                description != null && description.isTextual() ? description.textValue() : null,
                schema == null || schema.isNull() ? null : schema,
                node.path("strictJsonSchema").asBoolean(false));
    }

    public JsonNode toJson() {
        ObjectNode node = JSON.createObjectNode();
        node.put("toolName", toolName);
        if (toolDescription != null) node.put("toolDescription", toolDescription);
        if (inputJsonSchema != null) node.set("inputJsonSchema", inputJsonSchema);
        node.put("strictJsonSchema", strictJsonSchema);
        return node;
    }
}
