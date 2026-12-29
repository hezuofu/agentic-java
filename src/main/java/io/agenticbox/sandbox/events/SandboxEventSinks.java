package io.agenticbox.sandbox.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.sandbox.error.SandboxError;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Factory methods for the sink flavours shipped by the TypeScript implementation. */
public final class SandboxEventSinks {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SandboxEventSinks() {}

    /** Writes one JSON line per event, mirroring {@code createSandboxJsonlEventSink}. */
    public static SandboxEventSink jsonl(Consumer<String> writer) {
        if (writer == null) {
            throw new IllegalArgumentException("writer must not be null");
        }
        return event -> writer.accept(toJson(event) + "\n");
    }

    /** Delivers each event to every child sink, isolating failures like {@code allSettled}. */
    public static SandboxEventSink chained(SandboxEventSink... sinks) {
        if (sinks == null || sinks.length == 0) {
            throw new IllegalArgumentException("at least one sink is required");
        }
        List<SandboxEventSink> children = List.of(sinks);
        return event -> {
            for (SandboxEventSink child : children) {
                try {
                    child.accept(event);
                } catch (Exception ignored) {
                    // Isolated: one child failing must not skip the others.
                }
            }
        };
    }

    /** POSTs each event as JSON to an endpoint, mirroring {@code createSandboxHttpEventSink}. */
    public static SandboxEventSink http(String endpoint, Map<String, String> headers, HttpClient client) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("endpoint must not be blank");
        }
        HttpClient httpClient = client == null ? HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build() : client;

        Map<String, String> merged = new LinkedHashMap<>();
        merged.put("content-type", "application/json");
        if (headers != null) {
            merged.putAll(headers);
        }

        return event -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(toJson(event), StandardCharsets.UTF_8));
            merged.forEach(builder::header);
            HttpResponse<String> response = httpClient.send(
                builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String body = response.body();
                String detail = body == null || body.isEmpty() ? "" : ": " + body;
                throw new IllegalStateException(
                    "Sandbox event HTTP sink failed with status " + response.statusCode() + detail
                );
            }
        };
    }

    /** Converts any throwable into the event error payload, mirroring {@code serializeSandboxEventError}. */
    public static SandboxEventError serializeError(Throwable error) {
        if (error == null) {
            return SandboxEventError.ofMessage("null");
        }
        if (error instanceof SandboxError sandboxError) {
            return new SandboxEventError(
                sandboxError.getClass().getSimpleName(),
                sandboxError.getMessage() == null ? "" : sandboxError.getMessage(),
                sandboxError.code().wireValue(),
                sandboxError.retryable()
            );
        }
        return new SandboxEventError(
            error.getClass().getSimpleName(),
            error.getMessage() == null ? error.toString() : error.getMessage(),
            null,
            null
        );
    }

    public static String toJson(SandboxEvent event) {
        try {
            return MAPPER.writeValueAsString(event.toJson());
        } catch (Exception e) {
            throw new IllegalStateException("failed to serialize sandbox event", e);
        }
    }
}
