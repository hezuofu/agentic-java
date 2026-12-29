package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * Inline media helpers mirroring {@code src/utils/inlineData.ts}.
 *
 * <p>{@code getInlineMediaType} reads {@code mediaType} or {@code mimeType} from a media
 * record; {@code formatInlineData} produces a {@code data:<mediaType>;base64,<data>} URI
 * (or bare base64) exactly like the TypeScript helper.
 */
public final class InlineData {
    private InlineData() {}

    /** Returns the declared media type, preferring {@code mediaType} over {@code mimeType}. */
    public static String getInlineMediaType(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        String mediaType = value.path("mediaType").asText();
        if (!mediaType.isEmpty()) {
            return mediaType;
        }
        String mimeType = value.path("mimeType").asText();
        if (!mimeType.isEmpty()) {
            return mimeType;
        }
        return null;
    }

    /** Formats an already-base64 string; a {@code data:} URI is passed through unchanged. */
    public static String formatInlineData(String data, String mediaType) {
        Objects.requireNonNull(data, "data");
        if (data.startsWith("data:")) {
            return data;
        }
        return mediaType == null || mediaType.isEmpty() ? data : "data:" + mediaType + ";base64," + data;
    }

    /** Formats raw bytes as an inline data URI. */
    public static String formatInlineData(byte[] data, String mediaType) {
        Objects.requireNonNull(data, "data");
        String base64 = Base64.encodeUint8ArrayToBase64(data);
        return mediaType == null || mediaType.isEmpty() ? base64 : "data:" + mediaType + ";base64," + base64;
    }
}
