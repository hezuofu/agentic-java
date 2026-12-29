package io.agenticbox.sandbox.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Envelope shape: first-class fields must not be duplicated inside provider state. */
class SessionStateEnvelopeProviderStateTest {

    @Test
    void sdkEnvelopeFieldsAreStrippedFromProviderState() {
        Map<String, Object> providerState = new LinkedHashMap<>();
        providerState.put("manifest", Map.of("root", "/stale"));
        providerState.put("snapshot", "stale-snapshot");
        providerState.put("snapshotFingerprint", "stale");
        providerState.put("snapshotFingerprintVersion", "1");
        providerState.put("workspaceReady", true);
        providerState.put("exposedPorts", Map.of("8080", "stale"));
        providerState.put("keepMe", "kept");

        Map<String, Object> stripped =
            SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields("unix_local", providerState);

        assertEquals(Map.of("keepMe", "kept"), stripped);
    }

    @Test
    void dockerSessionIdentityIsStrippedOnlyForDocker() {
        Map<String, Object> providerState = Map.of("sessionIdentity", "abc", "containerId", "c1");

        Map<String, Object> docker =
            SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields("docker", providerState);
        Map<String, Object> other =
            SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields("unix_local", providerState);

        assertFalse(docker.containsKey("sessionIdentity"));
        assertTrue(other.containsKey("sessionIdentity"));
        assertEquals("c1", docker.get("containerId"));
    }

    @Test
    void ofAppliesTheStripping() {
        Map<String, Object> providerState = new LinkedHashMap<>();
        providerState.put("manifest", Map.of("root", "/stale"));
        providerState.put("workspaceReady", true);

        SandboxSessionStateEnvelope envelope = SandboxSessionStateEnvelope.of(
            "unix_local", Map.of("root", "/workspace"), providerState);

        assertEquals(Map.of("root", "/workspace"), envelope.manifest());
        assertTrue(envelope.providerState().isEmpty(), envelope.providerState().toString());
        assertFalse(envelope.workspaceReady(), "the envelope field is the single source of truth");
    }

    @Test
    void emptyProviderStateStaysEmpty() {
        assertTrue(SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields("docker", null)
            .isEmpty());
        assertTrue(SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields("docker", Map.of())
            .isEmpty());
    }
}
