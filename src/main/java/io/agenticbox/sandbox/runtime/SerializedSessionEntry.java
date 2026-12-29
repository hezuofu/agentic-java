package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-agent entry of the serialized sandbox runtime state. Mirrors
 * {@code SerializedSandboxSessionEntry} in {@code runtime/sessionState.ts}.
 *
 * @param preservedOwnedSession true when the entry may be re-adopted after a run
 * @param reuseLiveSession true when the entry points at a still-running session
 * @param requiresFreshCreation true when the previous session must not be resumed
 */
public record SerializedSessionEntry(
    String backendId,
    String currentAgentKey,
    String currentAgentName,
    SandboxSessionStateEnvelope sessionState,
    boolean preservedOwnedSession,
    boolean reuseLiveSession,
    boolean requiresFreshCreation
) {

    public SerializedSessionEntry {
        if (backendId == null || backendId.isBlank()) {
            throw new IllegalArgumentException("serialized session entry requires a backendId");
        }
        if (currentAgentKey == null || currentAgentKey.isBlank()) {
            throw new IllegalArgumentException("serialized session entry requires a currentAgentKey");
        }
        if (sessionState == null) {
            throw new IllegalArgumentException("serialized session entry requires a sessionState");
        }
        if (currentAgentName == null) {
            currentAgentName = "";
        }
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("backendId", backendId);
        json.put("currentAgentKey", currentAgentKey);
        json.put("currentAgentName", currentAgentName);
        json.put("sessionState", sessionState.toJson());
        if (preservedOwnedSession) {
            json.put("preservedOwnedSession", true);
        }
        if (reuseLiveSession) {
            json.put("reuseLiveSession", true);
        }
        if (requiresFreshCreation) {
            json.put("requiresFreshCreation", true);
        }
        return json;
    }

    public static SerializedSessionEntry fromJson(Map<String, Object> json) {
        if (json == null) {
            throw new IllegalArgumentException("serialized session entry must be an object");
        }
        if (!(json.get("backendId") instanceof String backendId) || backendId.isBlank()) {
            throw new IllegalArgumentException("serialized session entry requires a backendId");
        }
        if (!(json.get("currentAgentKey") instanceof String agentKey) || agentKey.isBlank()) {
            throw new IllegalArgumentException("serialized session entry requires a currentAgentKey");
        }
        if (!(json.get("sessionState") instanceof Map<?, ?> stateJson)) {
            throw new IllegalArgumentException("serialized session entry requires a sessionState");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> stateMap = (Map<String, Object>) stateJson;
        return new SerializedSessionEntry(
            backendId,
            agentKey,
            json.get("currentAgentName") instanceof String name ? name : "",
            SandboxSessionStateEnvelope.fromJson(stateMap),
            Boolean.TRUE.equals(json.get("preservedOwnedSession")),
            Boolean.TRUE.equals(json.get("reuseLiveSession")),
            Boolean.TRUE.equals(json.get("requiresFreshCreation"))
        );
    }
}
