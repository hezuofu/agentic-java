package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Outcome of a single executed shell command, mirroring {@code ShellCallOutcome}
 * in src/types/protocol.ts ({@code {type:'timeout'}} or
 * {@code {type:'exit', exitCode: number|null}}).
 */
public sealed interface ShellCallOutcome {
    String type();

    JsonNode toJson();

    static ShellCallOutcome fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Outcome must be an object");
        }
        String type = node.path("type").asText();
        if ("timeout".equals(type)) {
            return new Timeout();
        }
        if ("exit".equals(type)) {
            JsonNode exitCode = node.get("exitCode");
            Integer code = null;
            if (exitCode != null && !exitCode.isNull()) {
                if (!exitCode.isNumber()) {
                    throw new IllegalArgumentException("exitCode must be a number or null");
                }
                code = exitCode.intValue();
            }
            return new Exit(code);
        }
        throw new IllegalArgumentException("Unknown outcome type: " + type);
    }

    record Timeout() implements ShellCallOutcome {
        @Override public String type() { return "timeout"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode().put("type", type());
        }
    }

    record Exit(Integer exitCode) implements ShellCallOutcome {
        @Override public String type() { return "exit"; }
        @Override public JsonNode toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode().put("type", type());
            if (exitCode != null) {
                node.put("exitCode", exitCode);
            } else {
                node.putNull("exitCode");
            }
            return node;
        }
    }
}
