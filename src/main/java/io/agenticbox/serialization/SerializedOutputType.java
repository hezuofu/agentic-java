package io.agenticbox.serialization;

import io.agenticbox.types.Aliases;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;

/**
 * The {@code outputType} value sent to a model, mirroring {@code SerializedOutputType} in
 * {@code model.ts}: either a JSON schema or the literal {@code "text"}.
 */
public sealed interface SerializedOutputType
        permits SerializedOutputType.Schema, SerializedOutputType.Text {

    String TEXT = "text";

    /** A structured output schema. */
    record Schema(JsonNode schema) implements SerializedOutputType {
        public Schema {
            if (schema == null) throw new IllegalArgumentException("Output schema must not be null.");
        }

        @Override
        public JsonNode toJson() {
            return schema;
        }
    }

    /** Unstructured text output. */
    record Text() implements SerializedOutputType {
        public static final Text INSTANCE = new Text();

        @Override
        public JsonNode toJson() {
            return TextNode.valueOf(TEXT);
        }
    }

    JsonNode toJson();

    /** Reads either branch; {@code "text"} selects {@link Text}, anything else must be a schema. */
    static SerializedOutputType parse(JsonNode node) {
        if (node == null || node.isNull()) {
            throw new IllegalArgumentException("Serialized output type must not be null.");
        }
        if (node.isTextual()) {
            if (!TEXT.equals(node.textValue())) {
                throw new IllegalArgumentException(
                        "Serialized output type must be 'text' or a JSON schema object.");
            }
            return Text.INSTANCE;
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException(
                    "Serialized output type must be 'text' or a JSON schema object.");
        }
        return new Schema(node);
    }

    /** The marker used by callers that only have the Java alias. */
    static SerializedOutputType text() {
        return new Text();
    }

    /** Narrows a Java output-type alias to the wire shape. */
    static SerializedOutputType of(Object outputType) {
        if (outputType instanceof JsonNode node) return parse(node);
        if (outputType == Aliases.TextOutput.VALUE) return Text.INSTANCE;
        throw new IllegalArgumentException(
                "Output type must be a JSON schema or 'text', got "
                        + (outputType == null ? "null" : outputType.getClass().getName()));
    }
}
