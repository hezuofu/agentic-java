package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Describes the work to perform when executing a shell tool call, mirroring
 * {@code ShellAction} in src/types/protocol.ts. {@code commands} is the ordered
 * list of commands to run; {@code timeoutMs} and {@code maxOutputLength} are
 * optional non-negative limits enforced by the host.
 */
public record ShellAction(List<String> commands, Integer timeoutMs, Integer maxOutputLength) {
    public ShellAction {
        commands = commands == null ? List.of() : List.copyOf(commands);
        if (timeoutMs != null && timeoutMs < 0) {
            throw new IllegalArgumentException("timeoutMs must be >= 0");
        }
        if (maxOutputLength != null && maxOutputLength < 0) {
            throw new IllegalArgumentException("maxOutputLength must be >= 0");
        }
    }

    public ShellAction(List<String> commands) {
        this(commands, null, null);
    }

    public JsonNode toJson() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        ArrayNode arr = node.putArray("commands");
        commands.forEach(arr::add);
        if (timeoutMs != null) {
            node.put("timeoutMs", timeoutMs);
        }
        if (maxOutputLength != null) {
            node.put("maxOutputLength", maxOutputLength);
        }
        return node;
    }

    public static ShellAction fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Shell action must be an object");
        }
        JsonNode commandsNode = node.get("commands");
        if (commandsNode == null || !commandsNode.isArray()) {
            throw new IllegalArgumentException("Missing 'commands' array");
        }
        List<String> commands = new ArrayList<>();
        for (JsonNode item : commandsNode) {
            if (!item.isTextual()) {
                throw new IllegalArgumentException("commands must contain strings");
            }
            commands.add(item.textValue());
        }
        return new ShellAction(commands, optInt(node, "timeoutMs"), optInt(node, "maxOutputLength"));
    }

    private static Integer optInt(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            throw new IllegalArgumentException("Field must be a number: " + name);
        }
        return value.intValue();
    }
}
