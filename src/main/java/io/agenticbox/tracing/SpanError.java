package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;

/** Mirrors the TypeScript {@code SpanError} ({@code message} + optional {@code data}). */
public record SpanError(String message, JsonNode data) {
    public SpanError {
        if (message == null) {
            throw new IllegalArgumentException("SpanError message is required");
        }
        data = data == null ? null : data.deepCopy();
    }

    public SpanError(String message) {
        this(message, null);
    }

    @Override public JsonNode data() {
        return data == null ? null : data.deepCopy();
    }
}
