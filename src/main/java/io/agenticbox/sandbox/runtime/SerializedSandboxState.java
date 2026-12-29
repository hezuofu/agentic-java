package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sandbox runtime state persisted on a run (TS {@code SerializedSandboxState}): the active agent's
 * entry plus every agent key that has a session. This is the data layer the
 * {@code SandboxRuntimeManager} reads and writes; the mount-authority sanitization performed by
 * {@code sanitizeSerializedSandboxState} is not implemented yet.
 */
public record SerializedSandboxState(
    String backendId,
    String currentAgentKey,
    String currentAgentName,
    SandboxSessionStateEnvelope sessionState,
    Map<String, SerializedSessionEntry> sessionsByAgent
) {

    public SerializedSandboxState {
        if (backendId == null || backendId.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a backendId");
        }
        if (currentAgentKey == null || currentAgentKey.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a currentAgentKey");
        }
        if (sessionState == null) {
            throw new IllegalArgumentException("serialized sandbox state requires a sessionState");
        }
        if (currentAgentName == null) {
            currentAgentName = "";
        }
        sessionsByAgent = sessionsByAgent == null ? Map.of() : Map.copyOf(sessionsByAgent);
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("backendId", backendId);
        json.put("currentAgentKey", currentAgentKey);
        json.put("currentAgentName", currentAgentName);
        json.put("sessionState", sessionState.toJson());
        Map<String, Object> sessions = new LinkedHashMap<>();
        sessionsByAgent.forEach((key, entry) -> sessions.put(key, entry.toJson()));
        json.put("sessionsByAgent", sessions);
        return json;
    }

    public static SerializedSandboxState fromJson(Map<String, Object> json) {
        if (json == null) {
            throw new IllegalArgumentException("serialized sandbox state must be an object");
        }
        if (!(json.get("backendId") instanceof String backendId) || backendId.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a backendId");
        }
        if (!(json.get("currentAgentKey") instanceof String agentKey) || agentKey.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a currentAgentKey");
        }
        if (!(json.get("sessionState") instanceof Map<?, ?> stateJson)) {
            throw new IllegalArgumentException("serialized sandbox state requires a sessionState");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> stateMap = (Map<String, Object>) stateJson;

        Map<String, SerializedSessionEntry> sessions = new LinkedHashMap<>();
        if (json.get("sessionsByAgent") instanceof Map<?, ?> sessionsJson) {
            for (Map.Entry<?, ?> entry : sessionsJson.entrySet()) {
                if (!(entry.getValue() instanceof Map<?, ?> entryJson)) {
                    throw new IllegalArgumentException(
                        "sessionsByAgent[\"" + entry.getKey() + "\"] must be an object"
                    );
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> entryMap = (Map<String, Object>) entryJson;
                sessions.put(String.valueOf(entry.getKey()), SerializedSessionEntry.fromJson(entryMap));
            }
        }

        return new SerializedSandboxState(
            backendId,
            agentKey,
            json.get("currentAgentName") instanceof String name ? name : "",
            SandboxSessionStateEnvelope.fromJson(stateMap),
            sessions
        );
    }
}
