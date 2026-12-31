package io.agenticbox.sandbox.events;

import java.util.Map;

/**
 * Options for {@link SandboxEventSinks#http(SandboxHttpEventSinkOptions)}, mirroring
 * {@code SandboxHttpEventSinkOptions} in {@code events.ts}.
 *
 * @param endpoint absolute URL receiving one JSON POST per event
 * @param fetch transport, or {@code null} to fail loudly on first use like TypeScript's missing
 *     global {@code fetch}
 * @param headers extra headers merged under {@code content-type}
 */
public record SandboxHttpEventSinkOptions(String endpoint, SandboxHttpEventFetch fetch,
                                          Map<String, String> headers) {

    public SandboxHttpEventSinkOptions {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("endpoint must not be blank");
        }
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public static SandboxHttpEventSinkOptions of(String endpoint, SandboxHttpEventFetch fetch) {
        return new SandboxHttpEventSinkOptions(endpoint, fetch, Map.of());
    }
}
