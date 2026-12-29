package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Objects;

/**
 * Result of a computer screenshot, mirroring {@code ComputerToolOutput} in
 * src/types/protocol.ts. {@code data} is base64-encoded image data or a URL.
 */
public record ComputerToolOutput(String data, JsonNode providerData) {
    public ComputerToolOutput {
        data = Objects.requireNonNull(data, "data");
        providerData = providerData == null ? null : providerData.deepCopy();
    }

    public ComputerToolOutput(String data) {
        this(data, null);
    }

    /** Wire type literal {@code computer_screenshot}. */
    public String type() {
        return "computer_screenshot";
    }

    @Override
    public JsonNode providerData() {
        return providerData == null ? null : providerData.deepCopy();
    }

    public JsonNode toJson() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("type", type());
        node.put("data", data);
        if (providerData != null) {
            node.set("providerData", providerData.deepCopy());
        }
        return node;
    }

    public static ComputerToolOutput fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Computer tool output must be an object");
        }
        JsonNode dataNode = node.get("data");
        if (dataNode == null || !dataNode.isTextual()) {
            throw new IllegalArgumentException("Missing 'data' field");
        }
        JsonNode providerData = node.get("providerData");
        return new ComputerToolOutput(dataNode.textValue(),
                providerData == null ? null : providerData.deepCopy());
    }
}
