package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What an error handler may return, mirroring {@code RunErrorHandlerResult} in
 * {@code src/runner/errorHandlers.ts}.
 *
 * <p>{@code includeInHistory} is an optional {@link Boolean} because TypeScript's
 * {@code !== false} rule cannot be expressed with a primitive: {@code null} means "absent" and
 * therefore include.</p>
 */
public record RunErrorHandlerResult(JsonNode finalOutput, Boolean includeInHistory) {

    public RunErrorHandlerResult {
        if (finalOutput == null) {
            throw new NullPointerException("finalOutput");
        }
        finalOutput = finalOutput.deepCopy();
    }

    public static RunErrorHandlerResult of(JsonNode finalOutput) {
        return new RunErrorHandlerResult(finalOutput, null);
    }

    public static RunErrorHandlerResult of(JsonNode finalOutput, Boolean includeInHistory) {
        return new RunErrorHandlerResult(finalOutput, includeInHistory);
    }

    /** {@code includeInHistory !== false}: absent means include. */
    public boolean includesInHistory() {
        return includeInHistory == null || includeInHistory;
    }

    @Override
    public JsonNode finalOutput() {
        return finalOutput.deepCopy();
    }
}
