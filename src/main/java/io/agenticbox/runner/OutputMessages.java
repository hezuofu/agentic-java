package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import java.util.List;

/**
 * Reads the text and refusal parts out of an assistant message, mirroring
 * {@code getTextFromOutputMessage}, {@code getLastTextFromOutputMessage} and
 * {@code getRefusalFromOutputMessage} in {@code src/utils/messages.ts}.
 *
 * <p>An item's payload is either the bare text a simple model supplies or the protocol message the
 * reference works with, so both shapes are accepted: a message is a node with
 * {@code type: "message"}, {@code role: "assistant"} and a {@code content} array whose parts carry
 * {@code output_text} / {@code refusal}. Anything else resolves to {@code null}, which is how the
 * reference reports "this item is not text I can read".</p>
 */
public final class OutputMessages {
    private OutputMessages() {}

    /** Whether {@code node} is an assistant message with a content array. */
    public static boolean isAssistantMessage(JsonNode node) {
        return node != null
                && node.isObject()
                && "message".equals(node.path("type").asText(null))
                && "assistant".equals(node.path("role").asText(null))
                && node.path("content").isArray();
    }

    /** The concatenated {@code output_text} parts, or {@code null} when the message has none. */
    public static String textFrom(JsonNode node) {
        if (!isAssistantMessage(node)) {
            return null;
        }
        var text = new StringBuilder();
        boolean sawText = false;
        for (var part : node.path("content")) {
            if (!"output_text".equals(part.path("type").asText(null))) {
                continue;
            }
            sawText = true;
            text.append(part.path("text").asText(""));
        }
        return sawText ? text.toString() : null;
    }

    /** The last {@code output_text} part, or {@code null} when the last part is not text. */
    public static String lastTextFrom(JsonNode node) {
        if (!isAssistantMessage(node)) {
            return null;
        }
        JsonNode content = node.path("content");
        if (!content.isArray() || content.isEmpty()) {
            return null;
        }
        var last = content.get(content.size() - 1);
        if (!"output_text".equals(last.path("type").asText(null))) {
            return null;
        }
        return last.path("text").asText("");
    }

    /** The concatenated {@code refusal} parts, or {@code null} when the message has none. */
    public static String refusalFrom(JsonNode node) {
        if (!isAssistantMessage(node)) {
            return null;
        }
        var refusal = new StringBuilder();
        boolean sawRefusal = false;
        for (var part : node.path("content")) {
            if (!"refusal".equals(part.path("type").asText(null))) {
                continue;
            }
            sawRefusal = true;
            refusal.append(part.path("refusal").asText(""));
        }
        return sawRefusal ? refusal.toString() : null;
    }

    /**
     * The text an item contributes to a final output: its bare text when the model supplied one, or
     * the message text it carries. {@code null} when the item is neither.
     */
    public static String textOf(Model.Item item) {
        if (item == null) {
            return null;
        }
        var data = item.data();
        if (data != null && data.isTextual()) {
            return data.textValue();
        }
        return textFrom(data);
    }

    /** The refusal an item carries, or {@code null}. */
    public static String refusalOf(Model.Item item) {
        return item == null ? null : refusalFrom(item.data());
    }

    /**
     * The refusal a response reports, following the reference's scan: the <em>last</em> assistant
     * message decides (the scan runs backwards over the turn's items), and a message that also
     * carries text is a completed answer rather than a refusal. A {@code commentary}-phased
     * message before the refusal therefore never hides it.
     */
    public static String refusalIn(List<Model.Item> items) {
        for (int i = items.size() - 1; i >= 0; i--) {
            var item = items.get(i);
            if (item == null || item.kind() != Model.Kind.ASSISTANT) {
                continue;
            }
            if (!isAssistantMessage(item.data())) {
                continue;
            }
            var refusal = refusalFrom(item.data());
            if (refusal != null && textFrom(item.data()) == null) {
                return refusal;
            }
            return null;
        }
        return null;
    }
}
