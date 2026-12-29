package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.tools.hosted.Computer.Button;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A computer action sent to the model, mirroring the {@code computerActions}
 * discriminated union in src/types/protocol.ts.
 */
public sealed interface ComputerAction {
    String type();

    JsonNode toJson();

    static ComputerAction fromJson(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Computer action must be an object");
        }
        String type = node.path("type").asText();
        switch (type) {
            case "screenshot":
                return new Screenshot();
            case "click":
                return new Click(requireInt(node, "x"), requireInt(node, "y"),
                        Button.valueOf(requireText(node, "button").toUpperCase()));
            case "double_click":
                return new DoubleClick(requireInt(node, "x"), requireInt(node, "y"));
            case "scroll":
                return new Scroll(requireInt(node, "x"), requireInt(node, "y"),
                        requireInt(node, "scroll_x"), requireInt(node, "scroll_y"));
            case "type":
                return new Type(requireText(node, "text"));
            case "wait":
                return new Wait();
            case "move":
                return new Move(requireInt(node, "x"), requireInt(node, "y"));
            case "keypress":
                return new Keypress(requireStringList(node, "keys"));
            case "drag":
                return new Drag(requirePointList(node, "path"));
            default:
                throw new IllegalArgumentException("Unknown computer action type: " + type);
        }
    }

    private static int requireInt(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isNumber()) {
            throw new IllegalArgumentException("Missing or non-numeric field: " + name);
        }
        return value.intValue();
    }

    private static String requireText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException("Missing or non-text field: " + name);
        }
        return value.textValue();
    }

    private static List<String> requireStringList(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isArray()) {
            throw new IllegalArgumentException("Missing or non-array field: " + name);
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                throw new IllegalArgumentException("Non-text element in " + name);
            }
            out.add(item.textValue());
        }
        return List.copyOf(out);
    }

    private static List<Point> requirePointList(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || !value.isArray()) {
            throw new IllegalArgumentException("Missing or non-array field: " + name);
        }
        List<Point> out = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isObject() || !item.path("x").isNumber() || !item.path("y").isNumber()) {
                throw new IllegalArgumentException("Invalid point in " + name);
            }
            out.add(new Point(item.path("x").intValue(), item.path("y").intValue()));
        }
        return List.copyOf(out);
    }

    /** A 2D point used by the {@code drag} action. */
    record Point(int x, int y) {}

    record Screenshot() implements ComputerAction {
        @Override public String type() { return "screenshot"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode().put("type", type());
        }
    }

    record Click(int x, int y, Button button) implements ComputerAction {
        public Click {
            Objects.requireNonNull(button);
        }
        @Override public String type() { return "click"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode()
                    .put("type", type()).put("x", x).put("y", y)
                    .put("button", button.name().toLowerCase());
        }
    }

    record DoubleClick(int x, int y) implements ComputerAction {
        @Override public String type() { return "double_click"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode()
                    .put("type", type()).put("x", x).put("y", y);
        }
    }

    record Scroll(int x, int y, int scrollX, int scrollY) implements ComputerAction {
        @Override public String type() { return "scroll"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode()
                    .put("type", type()).put("x", x).put("y", y)
                    .put("scroll_x", scrollX).put("scroll_y", scrollY);
        }
    }

    record Type(String text) implements ComputerAction {
        public Type {
            text = Objects.requireNonNull(text);
        }
        @Override public String type() { return "type"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode().put("type", type()).put("text", text);
        }
    }

    record Wait() implements ComputerAction {
        @Override public String type() { return "wait"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode().put("type", type());
        }
    }

    record Move(int x, int y) implements ComputerAction {
        @Override public String type() { return "move"; }
        @Override public JsonNode toJson() {
            return JsonNodeFactory.instance.objectNode().put("type", type()).put("x", x).put("y", y);
        }
    }

    record Keypress(List<String> keys) implements ComputerAction {
        public Keypress {
            keys = keys == null ? List.of() : List.copyOf(keys);
        }
        @Override public String type() { return "keypress"; }
        @Override public JsonNode toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode().put("type", type());
            ArrayNode arr = node.putArray("keys");
            keys.forEach(arr::add);
            return node;
        }
    }

    record Drag(List<Point> path) implements ComputerAction {
        public Drag {
            path = path == null ? List.of() : List.copyOf(path);
        }
        @Override public String type() { return "drag"; }
        @Override public JsonNode toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode().put("type", type());
            ArrayNode arr = node.putArray("path");
            path.forEach(p -> arr.add(JsonNodeFactory.instance.objectNode()
                    .put("x", p.x()).put("y", p.y())));
            return node;
        }
    }
}
