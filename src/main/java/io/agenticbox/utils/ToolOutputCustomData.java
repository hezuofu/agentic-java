package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.error.UserError;
import java.util.function.Supplier;

/**
 * Normalization of tool-output custom data mirroring {@code normalizeToolOutputCustomData}
 * and {@code maybeExtractToolOutputCustomData} in {@code src/utils/customData.ts}.
 *
 * <p>Inputs must be JSON objects with string keys; {@code null}/{@code undefined} and empty
 * objects normalize to {@code null}. Because the framework already carries tool values as
 * {@link JsonNode}, the JSON-compatibility guard is satisfied by construction and the result
 * is a detached copy that never leaks retained input.
 */
public final class ToolOutputCustomData {
    private ToolOutputCustomData() {}

    /** Normalizes a custom-data value, returning {@code null} when absent or empty. */
    public static JsonNode normalize(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isObject()) {
            throw new UserError("customDataExtractor must return an object or null.");
        }
        if (value.size() == 0) {
            return null;
        }
        return value.deepCopy();
    }

    /** Runs an extractor supplier and normalizes its result, or returns {@code null}. */
    public static JsonNode maybeExtract(Supplier<JsonNode> extractor) {
        if (extractor == null) {
            return null;
        }
        return normalize(extractor.get());
    }
}
