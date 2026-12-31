package io.agenticbox.sandbox.events;

import java.util.function.Supplier;

/**
 * The response an HTTP event sink inspects, mirroring {@code SandboxHttpEventResponse} in
 * {@code events.ts}.
 *
 * <p>TypeScript models the body as a lazy {@code text()} callback so an unused body is never
 * read; Java takes a {@link Supplier} for the same reason. A supplier that throws is ignored and
 * the status text is used instead, exactly like the TypeScript {@code try/catch}.</p>
 */
public record SandboxHttpEventResponse(boolean ok, int status, String statusText,
                                       Supplier<String> text) {

    public SandboxHttpEventResponse {
        if (status <= 0) {
            throw new IllegalArgumentException("HTTP status must be positive, got " + status);
        }
    }

    /** A successful empty response. */
    public static SandboxHttpEventResponse ok(int status) {
        return new SandboxHttpEventResponse(true, status, null, null);
    }

    /** A failed response without a body. */
    public static SandboxHttpEventResponse failure(int status, String statusText) {
        return new SandboxHttpEventResponse(false, status, statusText, null);
    }

    /** A failed response whose body is read only when building the error detail. */
    public static SandboxHttpEventResponse failure(int status, String statusText,
                                                   Supplier<String> text) {
        return new SandboxHttpEventResponse(false, status, statusText, text);
    }

    /**
     * The {@code : detail} suffix used in the failure message: the body when readable and
     * non-empty, otherwise the status text, otherwise nothing.
     */
    public String errorDetail() {
        if (text != null) {
            try {
                String body = text.get();
                if (body != null && !body.isEmpty()) return ": " + body;
            } catch (RuntimeException ignored) {
                // Mirror TS: a failed body read falls back to the status text.
            }
        }
        return statusText != null && !statusText.isEmpty() ? ": " + statusText : "";
    }
}
