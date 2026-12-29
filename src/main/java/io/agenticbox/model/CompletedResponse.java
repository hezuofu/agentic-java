package io.agenticbox.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A self-contained snapshot of a completed model response carried by the
 * {@link StreamEvent.ResponseCompleted} event.
 *
 * <p>JSON-backed components are stored and returned as defensive copies.
 */
public record CompletedResponse(
        String id,
        String requestId,
        JsonNode usage,
        JsonNode rawUsage,
        JsonNode output) {

    public CompletedResponse {
        usage = copy(usage);
        rawUsage = copy(rawUsage);
        output = copy(output);
    }

    @Override
    public JsonNode usage() {
        return copy(usage);
    }

    @Override
    public JsonNode rawUsage() {
        return copy(rawUsage);
    }

    @Override
    public JsonNode output() {
        return copy(output);
    }

    private static JsonNode copy(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }
}
