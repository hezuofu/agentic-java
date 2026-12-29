package io.agenticbox.sandbox.session;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Persisted form of a sandbox session state. Mirrors {@code SandboxSessionStateEnvelope} in
 * {@code sandbox/session.ts}: the manifest is kept as a plain record because the runtime resolves
 * it back into a rich manifest when resuming.
 *
 * @param version state schema version, see {@link SandboxSessionStateVersions}
 * @param backendId identifier of the sandbox client that produced the state
 * @param environmentPreparationClient true when the client prepared the environment (TS {@code 'client'})
 * @param manifest serialized manifest record
 * @param snapshot resolved snapshot handle, or null
 * @param snapshotFingerprint fingerprint of the snapshot contents, or null
 * @param snapshotFingerprintVersion fingerprint algorithm version, or null
 * @param workspaceReady whether the workspace root exists and is usable
 * @param exposedPorts resolved endpoints keyed by container port
 * @param providerState backend-private state
 */
public record SandboxSessionStateEnvelope(
    int version,
    String backendId,
    boolean environmentPreparationClient,
    Map<String, Object> manifest,
    Object snapshot,
    String snapshotFingerprint,
    String snapshotFingerprintVersion,
    boolean workspaceReady,
    Map<String, ExposedPortEndpoint> exposedPorts,
    Map<String, Object> providerState
) {

    private static final String ENVIRONMENT_PREPARATION_CLIENT = "client";

    public SandboxSessionStateEnvelope {
        SandboxSessionStateVersions.requireSupported(version, "sandbox session state");
        if (backendId == null || backendId.isBlank()) {
            throw new IllegalArgumentException("sandbox session state backendId must not be blank");
        }
        manifest = manifest == null ? Map.of() : Map.copyOf(manifest);
        exposedPorts = exposedPorts == null ? Map.of() : Map.copyOf(exposedPorts);
        providerState = providerState == null ? Map.of() : Map.copyOf(providerState);
    }

    public static SandboxSessionStateEnvelope of(
        String backendId, Map<String, Object> manifest, Map<String, Object> providerState
    ) {
        return new SandboxSessionStateEnvelope(
            SandboxSessionStateVersions.CURRENT, backendId, false, manifest,
            null, null, null, false, Map.of(), providerStateWithoutSdkEnvelopeFields(backendId, providerState)
        );
    }

    /**
     * Drops backend-private keys that duplicate first-class envelope fields. Without this a provider
     * state carrying its own {@code manifest} or {@code exposedPorts} would be written twice, and the
     * stale copy would win whenever the envelope copy is empty.
     */
    public static Map<String, Object> providerStateWithoutSdkEnvelopeFields(
        String backendId, Map<String, Object> providerState
    ) {
        if (providerState == null || providerState.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>(providerState);
        sanitized.remove("manifest");
        if ("docker".equals(backendId)) {
            sanitized.remove("sessionIdentity");
        }
        for (String key : java.util.List.of("snapshot", "snapshotFingerprint",
            "snapshotFingerprintVersion", "workspaceReady", "exposedPorts")) {
            sanitized.remove(key);
        }
        return sanitized;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("version", version);
        json.put("backendId", backendId);
        if (environmentPreparationClient) {
            json.put("environmentPreparation", ENVIRONMENT_PREPARATION_CLIENT);
        }
        json.put("manifest", manifest);
        if (snapshot != null) {
            json.put("snapshot", snapshot);
        }
        if (snapshotFingerprint != null) {
            json.put("snapshotFingerprint", snapshotFingerprint);
        }
        if (snapshotFingerprintVersion != null) {
            json.put("snapshotFingerprintVersion", snapshotFingerprintVersion);
        }
        json.put("workspaceReady", workspaceReady);
        if (!exposedPorts.isEmpty()) {
            Map<String, Object> ports = new LinkedHashMap<>();
            exposedPorts.forEach((port, endpoint) -> ports.put(port, endpoint.toJson()));
            json.put("exposedPorts", ports);
        }
        json.put("providerState", providerState);
        return json;
    }

    public static SandboxSessionStateEnvelope fromJson(Map<String, Object> json) {
        if (json == null) {
            throw new IllegalArgumentException("sandbox session state must be an object");
        }
        if (!(json.get("version") instanceof Number versionNumber)) {
            throw new IllegalArgumentException("sandbox session state requires a numeric version");
        }
        if (!(json.get("backendId") instanceof String backendText) || backendText.isBlank()) {
            throw new IllegalArgumentException("sandbox session state requires a backendId");
        }
        Object manifest = json.get("manifest");
        if (manifest != null && !(manifest instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("sandbox session state manifest must be an object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> manifestRecord = manifest == null ? Map.of() : (Map<String, Object>) manifest;

        Map<String, ExposedPortEndpoint> endpoints = new LinkedHashMap<>();
        if (json.get("exposedPorts") instanceof Map<?, ?> ports) {
            for (Map.Entry<?, ?> entry : ports.entrySet()) {
                if (!(entry.getValue() instanceof Map<?, ?> endpointJson)) {
                    throw new IllegalArgumentException(
                        "exposed port \"" + entry.getKey() + "\" must be an object"
                    );
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> endpointMap = (Map<String, Object>) endpointJson;
                endpoints.put(String.valueOf(entry.getKey()), ExposedPortEndpoint.fromJson(endpointMap));
            }
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> providerState = json.get("providerState") instanceof Map<?, ?> state
            ? (Map<String, Object>) state
            : Map.of();

        return new SandboxSessionStateEnvelope(
            versionNumber.intValue(),
            backendText,
            ENVIRONMENT_PREPARATION_CLIENT.equals(json.get("environmentPreparation")),
            manifestRecord,
            json.get("snapshot"),
            json.get("snapshotFingerprint") instanceof String fingerprint ? fingerprint : null,
            json.get("snapshotFingerprintVersion") instanceof String fingerprintVersion
                ? fingerprintVersion : null,
            Boolean.TRUE.equals(json.get("workspaceReady")),
            endpoints,
            providerState
        );
    }
}
