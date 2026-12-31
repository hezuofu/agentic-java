package io.agenticbox.types.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.Objects;

/**
 * A model-visible image payload, mirroring {@code ToolOutputImage} in
 * {@code src/types/protocol.ts}: {@code { type: 'image', image: { data, mediaType } }}.
 *
 * <p>TypeScript carries {@code data} as a {@code Uint8Array}. {@link #toJson()} emits it as
 * base64 because every transport the SDK targets (HTTP JSON, SSE, container stdout) serialises
 * binary as base64; {@link #fromJson(JsonNode)} accepts that form.</p>
 */
public record ToolOutputImage(byte[] data, String mediaType) {

    /** The protocol discriminator. */
    public static final String TYPE = "image";

    public ToolOutputImage {
        data = data == null ? new byte[0] : Arrays.copyOf(data, data.length);
        Objects.requireNonNull(mediaType, "mediaType");
    }

    public static ToolOutputImage of(byte[] data, String mediaType) {
        return new ToolOutputImage(data, mediaType);
    }

    public String type() {
        return TYPE;
    }

    @Override
    public byte[] data() {
        return Arrays.copyOf(data, data.length);
    }

    public int byteLength() {
        return data.length;
    }

    /** {@code {"type":"image","image":{"data":"<base64>","mediaType":"..."}}}. */
    public JsonNode toJson() {
        ObjectNode image = JsonNodeFactory.instance.objectNode();
        image.put("data", java.util.Base64.getEncoder().encodeToString(data));
        image.put("mediaType", mediaType);
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("type", TYPE);
        node.set("image", image);
        return node;
    }

    /** Reads the protocol shape; {@code data} may be base64 or an array of byte values. */
    public static ToolOutputImage fromJson(JsonNode node) {
        Objects.requireNonNull(node, "node");
        JsonNode image = node.get("image");
        if (image == null || !image.isObject()) {
            throw new IllegalArgumentException("Tool output image must carry an 'image' object.");
        }
        JsonNode data = image.get("data");
        byte[] bytes;
        if (data == null || data.isNull()) {
            bytes = new byte[0];
        } else if (data.isTextual()) {
            bytes = java.util.Base64.getDecoder().decode(data.asText());
        } else if (data.isArray()) {
            bytes = new byte[data.size()];
            for (int index = 0; index < data.size(); index++) {
                bytes[index] = (byte) data.get(index).asInt();
            }
        } else {
            throw new IllegalArgumentException("Tool output image data must be base64 or a byte array.");
        }
        JsonNode mediaType = image.get("mediaType");
        return new ToolOutputImage(bytes, mediaType == null ? "" : mediaType.asText());
    }
}
