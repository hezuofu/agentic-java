package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Result returned by a {@link Shell} implementation, mirroring {@code ShellResult}
 * in src/shell.ts. {@code output} holds one entry per executed command in order.
 */
public record ShellResult(List<ShellOutputResult> output, Integer maxOutputLength, JsonNode providerData) {
    public ShellResult {
        output = output == null ? List.of() : List.copyOf(output);
        providerData = providerData == null ? null : providerData.deepCopy();
    }

    public ShellResult(List<ShellOutputResult> output) {
        this(output, null, null);
    }

    @Override
    public JsonNode providerData() {
        return providerData == null ? null : providerData.deepCopy();
    }

    public JsonNode toJson() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        ArrayNode arr = node.putArray("output");
        output.forEach(o -> arr.add(o.toJson()));
        if (maxOutputLength != null) {
            node.put("maxOutputLength", maxOutputLength);
        }
        if (providerData != null) {
            node.set("providerData", providerData.deepCopy());
        }
        return node;
    }

    public static ShellResult fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Shell result must be an object");
        }
        List<ShellOutputResult> output = new ArrayList<>();
        JsonNode outputNode = node.get("output");
        if (outputNode != null && outputNode.isArray()) {
            for (JsonNode item : outputNode) {
                output.add(ShellOutputResult.fromJson(item));
            }
        }
        Integer maxOutputLength = null;
        JsonNode mol = node.get("maxOutputLength");
        if (mol != null && mol.isNumber()) {
            maxOutputLength = mol.intValue();
        }
        JsonNode providerData = node.get("providerData");
        return new ShellResult(output, maxOutputLength, providerData == null ? null : providerData.deepCopy());
    }
}
