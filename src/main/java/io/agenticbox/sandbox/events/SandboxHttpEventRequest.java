package io.agenticbox.sandbox.events;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The request the HTTP event sink sends, mirroring {@code SandboxHttpEventRequest} in
 * {@code events.ts}. Always a JSON POST.
 */
public record SandboxHttpEventRequest(String method, Map<String, String> headers, String body) {

    public static final String POST = "POST";

    public SandboxHttpEventRequest {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(body, "body");
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    /** A {@code POST} with a JSON body; the caller passes the already-merged headers. */
    public static SandboxHttpEventRequest jsonPost(Map<String, String> headers, String body) {
        return new SandboxHttpEventRequest(POST, headers, body);
    }

    /** Merges {@code content-type: application/json} under the caller's headers. */
    public SandboxHttpEventRequest withJsonContentType() {
        Map<String, String> merged = new LinkedHashMap<>();
        merged.put("content-type", "application/json");
        merged.putAll(headers);
        return new SandboxHttpEventRequest(method, merged, body);
    }
}
