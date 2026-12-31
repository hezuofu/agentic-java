package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import java.util.ArrayList;
import java.util.List;

/**
 * Output-message text extraction mirroring {@code src/utils/messages.ts}.
 *
 * <p>An assistant item's {@link Model.Item#data() data} may be either a JSON string (the
 * common compact form used by {@code Model.Item.assistant}) or a structured message envelope
 * with a {@code content} array of {@code output_text}/{@code refusal} parts. Both shapes are
 * handled. {@code getOutputText} mirrors the TypeScript helper: for ordinary (non-segmented)
 * responses the last assistant message's text is returned.
 */
public final class Messages {
    private Messages() {}

    /** Returns the text of the last {@code output_text} part, or {@code null}. */
    public static String getLastTextFromOutputMessage(Model.Item item) {
        if (item.kind() != Model.Kind.ASSISTANT) {
            return null;
        }
        JsonNode content = contentParts(item.data());
        if (content == null) {
            return item.data().isTextual() ? item.data().textValue() : null;
        }
        for (int i = content.size() - 1; i >= 0; i--) {
            JsonNode part = content.get(i);
            if (part.isObject() && "output_text".equals(part.path("type").asText())) {
                return part.path("text").asText();
            }
        }
        return null;
    }

    /** Returns all {@code output_text} text concatenated, or {@code null} if none. */
    public static String getTextFromOutputMessage(Model.Item item) {
        return collect(item, "output_text", "text");
    }

    /** Returns all {@code refusal} text concatenated, or {@code null} if none. */
    public static String getRefusalFromOutputMessage(Model.Item item) {
        return collect(item, "refusal", "refusal");
    }

    /** Returns the final output text of a model response, or {@code ""}. */
    public static String getOutputText(Model.Response response) {
        return getOutputText(response, false);
    }

    /**
     * Returns the final output text, optionally excluding assistant items whose data carries
     * a {@code phase} of {@code commentary}.
     */
    public static String getOutputText(Model.Response response, boolean excludeCommentary) {
        if (response == null) {
            return "";
        }
        List<Model.Item> items = response.items();
        List<Model.Item> filtered = new ArrayList<>();
        for (Model.Item item : items) {
            if (!excludeCommentary || !isCommentary(item)) {
                filtered.add(item);
            }
        }
        if (filtered.isEmpty()) {
            return "";
        }
        boolean sawSegmenter = false;
        boolean onlyMessagesAndSegmenters = true;
        for (Model.Item item : filtered) {
            boolean message = item.kind() == Model.Kind.SYSTEM
                    || item.kind() == Model.Kind.USER
                    || item.kind() == Model.Kind.ASSISTANT;
            boolean segmenter = isSegmenter(item);
            if (segmenter) {
                sawSegmenter = true;
            }
            if (!message && !segmenter) {
                onlyMessagesAndSegmenters = false;
            }
        }
        if (sawSegmenter && onlyMessagesAndSegmenters) {
            StringBuilder joined = new StringBuilder();
            for (Model.Item item : filtered) {
                if (item.kind() != Model.Kind.ASSISTANT) {
                    continue;
                }
                String piece = getTextFromOutputMessage(item);
                if (piece != null) {
                    joined.append(piece);
                }
            }
            return joined.toString();
        }
        for (int i = filtered.size() - 1; i >= 0; i--) {
            Model.Item item = filtered.get(i);
            if (item.kind() != Model.Kind.ASSISTANT) {
                continue;
            }
            String text = getTextFromOutputMessage(item);
            return text == null ? "" : text;
        }
        return "";
    }

    /** Returns whether the assistant item is marked {@code phase: "commentary"}. */
    public static boolean isCommentary(Model.Item item) {
        return "commentary".equals(item.data().path("phase").asText());
    }

    private static boolean isSegmenter(Model.Item item) {
        String type = item.data() == null ? "" : item.data().path("type").asText("");
        return "reasoning".equals(type) || "tool_search_call".equals(type)
                || "tool_search_output".equals(type);
    }

    private static String collect(Model.Item item, String type, String field) {
        if (item.kind() != Model.Kind.ASSISTANT) {
            return null;
        }
        JsonNode content = contentParts(item.data());
        if (content == null) {
            if (item.data().isTextual() && "output_text".equals(type)) {
                return item.data().textValue();
            }
            return null;
        }
        StringBuilder out = new StringBuilder();
        boolean saw = false;
        for (JsonNode part : content) {
            if (part.isObject() && type.equals(part.path("type").asText())) {
                saw = true;
                out.append(part.path(field).asText());
            }
        }
        return saw ? out.toString() : null;
    }

    private static JsonNode contentParts(JsonNode data) {
        if (data == null || data.isNull()) {
            return null;
        }
        JsonNode content = data.path("content");
        return content.isArray() ? content : null;
    }
}
