package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Objects;

/**
 * A single structured apply_patch operation, mirroring the
 * {@code ApplyPatchOperation} discriminated union in src/types/protocol.ts
 * ({@code create_file}, {@code update_file}, {@code delete_file}).
 */
public sealed interface ApplyPatchOperation {
    String type();

    JsonNode toJson();

    static ApplyPatchOperation fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Apply-patch operation must be an object");
        }
        String type = node.path("type").asText();
        switch (type) {
            case "create_file":
                return new CreateFile(requireText(node, "path"), requireText(node, "diff"));
            case "update_file":
                return new UpdateFile(requireText(node, "path"), requireText(node, "diff"), optText(node, "moveTo"));
            case "delete_file":
                return new DeleteFile(requireText(node, "path"));
            default:
                throw new IllegalArgumentException("Unknown apply-patch operation type: " + type);
        }
    }

    private static String requireText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException("Missing or non-text field: " + name);
        }
        return value.textValue();
    }

    private static String optText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Field must be a string: " + name);
        }
        return value.textValue();
    }

    /** Creates a new file from a V4A create diff. */
    record CreateFile(String path, String diff) implements ApplyPatchOperation {
        public CreateFile {
            path = Objects.requireNonNull(path, "path");
            diff = Objects.requireNonNull(diff, "diff");
        }
        @Override public String type() { return "create_file"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode().put("type", type()).put("path", path).put("diff", diff);
        }
    }

    /** Updates (or moves) an existing file based on a V4A diff. */
    record UpdateFile(String path, String diff, String moveTo) implements ApplyPatchOperation {
        public UpdateFile {
            path = Objects.requireNonNull(path, "path");
            diff = Objects.requireNonNull(diff, "diff");
        }
        public UpdateFile(String path, String diff) {
            this(path, diff, null);
        }
        @Override public String type() { return "update_file"; }
        @Override public JsonNode toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode().put("type", type()).put("path", path).put("diff", diff);
            if (moveTo != null && !moveTo.isBlank()) {
                node.put("moveTo", moveTo);
            }
            return node;
        }
    }

    /** Deletes an existing file. */
    record DeleteFile(String path) implements ApplyPatchOperation {
        public DeleteFile {
            path = Objects.requireNonNull(path, "path");
        }
        @Override public String type() { return "delete_file"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode().put("type", type()).put("path", path);
        }
    }
}
