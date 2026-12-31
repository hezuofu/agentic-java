package io.agenticbox.sandbox.events;

/**
 * Transport used by the HTTP event sink, mirroring {@code SandboxHttpEventFetch} in
 * {@code events.ts}.
 *
 * <p>TypeScript falls back to the global {@code fetch}; Java has no global, so a sink built from
 * {@link SandboxHttpEventSinkOptions} without a fetch throws the same "no fetch implementation"
 * error, and {@link SandboxEventSinks#http(String, java.util.Map, java.net.http.HttpClient)}
 * remains the JDK-transport default.</p>
 */
@FunctionalInterface
public interface SandboxHttpEventFetch {
    SandboxHttpEventResponse fetch(String endpoint, SandboxHttpEventRequest request)
            throws Exception;
}
