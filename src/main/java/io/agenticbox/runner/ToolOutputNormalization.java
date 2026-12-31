package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.utils.InlineData;
import io.agenticbox.utils.SmartString;
import java.util.Base64;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Projects whatever a tool returned into the protocol {@code input_text} / {@code input_image} /
 * {@code input_file} items the session stores. Mirrors
 * {@code runner/toolOutputNormalization.ts}.
 *
 * <p>The reference records which source fields contributed to the projection
 * ({@code ProjectionEvidence}) so checkpoint reconciliation can tell "the stored block says the
 * same thing" from "the projector silently dropped metadata". {@link #project(JsonNode,
 * UnaryOperator)} returns that flag alongside the item.
 */
public final class ToolOutputNormalization {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private ToolOutputNormalization() {}

    /** Result of {@link #project(JsonNode, UnaryOperator)}. */
    public record Projection(JsonNode item, boolean hasUnrepresentedFields) {}

    /**
     * Converts a tool output value into its protocol item, or {@code null} when the value is not one
     * of the structured shapes.
     *
     * @param value raw tool output (already JSON)
     * @param restoreInlineData hook the caller uses to reconcile inline base64 with stored bytes
     */
    public static Projection project(JsonNode value, UnaryOperator<String> restoreInlineData) {
        Evidence evidence = new Evidence(restoreInlineData);
        ObjectNode item = normalize(value, evidence);
        return item == null ? null : new Projection(item, evidence.hasUnrepresentedFields());
    }

    /** Normalizes an array of outputs, or {@code null} when any element is not structured. */
    public static ArrayNode normalizeAll(JsonNode output) {
        if (output == null || !output.isArray() || output.isEmpty()) {
            return null;
        }
        ArrayNode structured = JSON.arrayNode();
        for (JsonNode item : output) {
            ObjectNode normalized = normalize(item, null);
            if (normalized == null) {
                return null;
            }
            structured.add(normalized);
        }
        return structured;
    }

    private static final class Evidence {
        private final UnaryOperator<String> restoreInlineData;
        private final Map<JsonNode, Set<String>> represented = new IdentityHashMap<>();

        private Evidence(UnaryOperator<String> restoreInlineData) {
            this.restoreInlineData = restoreInlineData;
        }

        private void include(JsonNode source, String... keys) {
            if (source == null || !source.isObject()) {
                return;
            }
            Set<String> fields = represented.computeIfAbsent(source, key -> new LinkedHashSet<>());
            for (String key : keys) {
                fields.add(key);
            }
        }

        private boolean hasUnrepresentedFields() {
            for (Map.Entry<JsonNode, Set<String>> entry : represented.entrySet()) {
                var names = entry.getKey().fieldNames();
                while (names.hasNext()) {
                    if (!entry.getValue().contains(names.next())) {
                        return true;
                    }
                }
            }
            return false;
        }

        private String restore(String data) {
            return restoreInlineData == null ? data : restoreInlineData.apply(data);
        }
    }

    private static ObjectNode normalize(JsonNode value, Evidence evidence) {
        if (value == null || !value.isObject()) {
            return null;
        }
        String type = text(value.get("type"));
        ObjectNode item;
        if ("text".equals(type) && value.get("text") != null && value.get("text").isTextual()) {
            item = JSON.objectNode();
            item.put("type", "input_text");
            item.put("text", value.get("text").asText());
            if (evidence != null) {
                evidence.include(value, "text");
            }
        } else if ("image".equals(type)) {
            item = normalizeImage(value, evidence);
            if (item == null) {
                return null;
            }
            String detail = text(value.get("detail"));
            if (detail != null && !detail.isEmpty()) {
                item.put("detail", detail);
                if (evidence != null) {
                    evidence.include(value, "detail");
                }
            }
        } else if ("file".equals(type)) {
            item = normalizeFile(value, evidence);
            if (item == null) {
                return null;
            }
        } else {
            return null;
        }

        if (evidence != null) {
            evidence.include(value, "type");
        }
        JsonNode providerData = value.get("providerData");
        if (providerData != null && providerData.isObject()) {
            item.set("providerData", providerData.deepCopy());
            if (evidence != null && !providerData.isArray()) {
                evidence.include(value, "providerData");
            }
        }
        return item;
    }

    private static ObjectNode normalizeImage(JsonNode value, Evidence evidence) {
        ObjectNode item = JSON.objectNode();
        item.put("type", "input_image");
        JsonNode image = value.get("image");
        if (isNonEmptyString(image)) {
            if (evidence != null) {
                evidence.include(value, "image");
            }
            item.put("image", image.asText());
            return item;
        }
        if (image != null && image.isObject()) {
            JsonNode url = image.get("url");
            if (isNonEmptyString(url)) {
                if (evidence != null) {
                    evidence.include(value, "image");
                    evidence.include(image, "url");
                }
                item.put("image", url.asText());
                return item;
            }
            if (isInlineData(image.get("data"))) {
                if (evidence != null) {
                    evidence.include(value, "image");
                }
                item.put("image", normalizeImageData(value, image, evidence));
                return item;
            }
        }
        JsonNode imageUrl = value.get("imageUrl");
        if (isNonEmptyString(imageUrl)) {
            if (evidence != null) {
                evidence.include(value, "imageUrl");
            }
            item.put("image", imageUrl.asText());
            return item;
        }
        if (isInlineData(value.get("data"))) {
            item.put("image", normalizeImageData(value, value, evidence));
            return item;
        }
        if (image != null && image.isObject()) {
            String key = isNonEmptyString(image.get("fileId")) ? "fileId" : "id";
            if (isNonEmptyString(image.get(key))) {
                if (evidence != null) {
                    evidence.include(value, "image");
                    evidence.include(image, key);
                }
                item.putObject("image").put("id", image.get(key).asText());
                return item;
            }
        }
        JsonNode fileId = value.get("fileId");
        if (isNonEmptyString(fileId)) {
            if (evidence != null) {
                evidence.include(value, "fileId");
            }
            item.putObject("image").put("id", fileId.asText());
            return item;
        }
        return null;
    }

    private static String normalizeImageData(JsonNode value, JsonNode source, Evidence evidence) {
        String mediaType = InlineData.getInlineMediaType(source);
        if (mediaType == null) {
            mediaType = InlineData.getInlineMediaType(value);
        }
        String raw = source.get("data").asText();
        String data = evidence == null ? raw : evidence.restore(raw);
        String projected = InlineData.formatInlineData(data, mediaType);
        if (evidence != null) {
            evidence.include(source, "data");
            if (mediaType != null && projected.startsWith("data:" + mediaType + ";base64,")) {
                for (JsonNode record : new JsonNode[] {source, value}) {
                    for (String key : new String[] {"mediaType", "mimeType"}) {
                        if (record != null && mediaType.equals(text(record.get(key)))) {
                            evidence.include(record, key);
                        }
                    }
                }
            }
        }
        return projected;
    }

    private static ObjectNode normalizeFile(JsonNode value, Evidence evidence) {
        ObjectNode item = JSON.objectNode();
        item.put("type", "input_file");
        JsonNode file = value.get("file");
        if (isNonEmptyString(file)) {
            if (evidence != null) {
                evidence.include(value, "file");
            }
            item.put("file", file.asText());
            return item;
        }
        ObjectNode reference = null;
        if (file != null && file.isObject()) {
            reference = normalizeFileReference(file, false, evidence);
            if (reference != null && evidence != null) {
                evidence.include(value, "file");
            }
        }
        if (reference == null) {
            reference = normalizeFileReference(value, true, evidence);
        }
        if (reference == null) {
            return null;
        }
        if (reference.has("data")) {
            String mediaType = text(reference.get("mediaType"));
            if (mediaType == null || mediaType.isEmpty()) {
                mediaType = "text/plain";
            }
            item.put("file", asDataUrl(reference.get("data").asText(), mediaType));
        } else if (reference.has("url")) {
            item.putObject("file").put("url", reference.get("url").asText());
        } else if (reference.has("id")) {
            item.putObject("file").put("id", reference.get("id").asText());
        }
        if (reference.has("filename")) {
            item.put("filename", reference.get("filename").asText());
        }
        return item;
    }

    private static ObjectNode normalizeFileReference(
        JsonNode source, boolean legacy, Evidence evidence
    ) {
        String dataKey = legacy ? "fileData" : "data";
        JsonNode data = source.get(dataKey);
        if (isInlineData(data)) {
            String mediaType = text(source.get("mediaType"));
            String filename = text(source.get("filename"));
            if (mediaType == null || mediaType.isEmpty()
                || filename == null || filename.isEmpty()) {
                return null;
            }
            if (evidence != null) {
                evidence.include(source, dataKey, "mediaType", "filename");
            }
            ObjectNode reference = JSON.objectNode();
            String raw = data.asText();
            reference.put("data", evidence == null ? raw : evidence.restore(raw));
            reference.put("mediaType", mediaType);
            reference.put("filename", filename);
            return reference;
        }
        if (!legacy && data != null && !data.isNull()) {
            return null;
        }
        String urlKey = legacy ? "fileUrl" : "url";
        String idKey = legacy || !isNonEmptyString(source.get("id")) ? "fileId" : "id";
        String key = isNonEmptyString(source.get(urlKey)) ? urlKey : idKey;
        JsonNode reference = source.get(key);
        if (!isNonEmptyString(reference)) {
            return null;
        }
        if (evidence != null) {
            evidence.include(source, key);
        }
        ObjectNode result = JSON.objectNode();
        result.put(key.equals(urlKey) ? "url" : "id", reference.asText());
        String filename = text(source.get("filename"));
        if (filename != null && !filename.isEmpty()) {
            result.put("filename", filename);
            if (evidence != null) {
                evidence.include(source, "filename");
            }
        }
        return result;
    }

    private static boolean isInlineData(JsonNode value) {
        return value != null && value.isTextual() && !value.asText().isEmpty();
    }

    private static String text(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    private static boolean isNonEmptyString(JsonNode node) {
        return node != null && node.isTextual() && !node.asText().isEmpty();
    }

    private static String asDataUrl(String base64, String mediaType) {
        return mediaType == null || mediaType.isEmpty()
            ? base64
            : "data:" + mediaType + ";base64," + base64;
    }

    /**
     * Restores inline base64 that the SDK rendered as a byte preview, used when reconciling a
     * checkpoint against stored blocks. Mirrors the {@code '[byte array '} branch in
     * {@code storedToolOutputMatches}.
     */
    static String restoreBytePreview(String data, JsonNode storedBlock) {
        if (!data.startsWith("[byte array ") || storedBlock == null || !storedBlock.isObject()) {
            return data;
        }
        String type = text(storedBlock.get("type"));
        JsonNode inline = "input_image".equals(type) ? storedBlock.get("image")
            : "input_file".equals(type) ? storedBlock.get("file") : null;
        if (!isNonEmptyString(inline) || data.equals(inline.asText())) {
            return data;
        }
        try {
            String base64 = inline.asText().replaceFirst("^data:[^,]*;base64,", "");
            byte[] bytes = Base64.getDecoder().decode(base64);
            if (SmartString.formatByteArray(bytes).equals(data)) {
                return Base64.getEncoder().encodeToString(bytes);
            }
        } catch (IllegalArgumentException ignored) {
            // The prefix can also occur in literal data.
        }
        return data;
    }

    /** Serializes the projection for debugging. */
    static String render(JsonNode node) {
        return node == null ? "null" : Agent.json(node).toString();
    }
}
