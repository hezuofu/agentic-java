package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Objects;

/**
 * Output for a single executed command, mirroring {@code ShellCallOutputContent}
 * in src/types/protocol.ts ({@code stdout}, {@code stderr}, {@code outcome},
 * with passthrough of additional provider fields).
 */
public record ShellOutputResult(String stdout, String stderr, ShellCallOutcome outcome) {
    public ShellOutputResult {
        stdout = stdout == null ? "" : stdout;
        stderr = stderr == null ? "" : stderr;
        outcome = Objects.requireNonNull(outcome, "outcome");
    }

    public JsonNode toJson() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("stdout", stdout);
        node.put("stderr", stderr);
        node.set("outcome", outcome.toJson());
        return node;
    }

    public static ShellOutputResult fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Output must be an object");
        }
        String stdout = node.path("stdout").asText("");
        String stderr = node.path("stderr").asText("");
        ShellCallOutcome outcome = ShellCallOutcome.fromJson(node.get("outcome"));
        return new ShellOutputResult(stdout, stderr, outcome);
    }
}
