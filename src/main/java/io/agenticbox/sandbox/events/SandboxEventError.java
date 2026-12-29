package io.agenticbox.sandbox.events;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serialized error payload carried by a sandbox event. Mirrors TS {@code SandboxEventError};
 * optional fields are omitted from the wire form when {@code null}.
 */
public record SandboxEventError(String name, String message, String code, Boolean retryable) {

    public static SandboxEventError ofMessage(String message) {
        return new SandboxEventError(null, message, null, null);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        if (name != null) {
            json.put("name", name);
        }
        json.put("message", message == null ? "" : message);
        if (code != null) {
            json.put("code", code);
        }
        if (retryable != null) {
            json.put("retryable", retryable);
        }
        return json;
    }
}
