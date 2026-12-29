package io.agenticbox.sandbox.events;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A single sandbox operation event. Mirrors TS {@code SandboxOperationEvent}: the wire form always
 * carries {@code type: "sandbox_operation"}.
 */
public record SandboxEvent(
    String name,
    SandboxEventPhase phase,
    String timestamp,
    Map<String, Object> data,
    Long durationMs,
    SandboxEventError error
) {

    public static final String TYPE = "sandbox_operation";

    public SandboxEvent {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("event name must not be blank");
        }
        if (phase == null) {
            throw new IllegalArgumentException("event phase must not be null");
        }
        if (timestamp == null || timestamp.isBlank()) {
            timestamp = Instant.now().toString();
        }
        data = data == null ? null : Map.copyOf(data);
    }

    public static SandboxEvent start(String name, Map<String, Object> data) {
        return new SandboxEvent(name, SandboxEventPhase.START, Instant.now().toString(), data, null, null);
    }

    public static SandboxEvent end(String name, Map<String, Object> data, Long durationMs) {
        return new SandboxEvent(name, SandboxEventPhase.END, Instant.now().toString(), data, durationMs, null);
    }

    public static SandboxEvent error(String name, Map<String, Object> data, Long durationMs, SandboxEventError error) {
        return new SandboxEvent(name, SandboxEventPhase.ERROR, Instant.now().toString(), data, durationMs, error);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", TYPE);
        json.put("name", name);
        json.put("phase", phase.wireValue());
        json.put("timestamp", timestamp);
        if (data != null && !data.isEmpty()) {
            json.put("data", data);
        }
        if (durationMs != null) {
            json.put("durationMs", durationMs);
        }
        if (error != null) {
            json.put("error", error.toJson());
        }
        return json;
    }
}
