package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.session.ExposedPortEndpoint;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateVersions;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SerializedStateTest {

    private static SandboxSessionStateEnvelope envelope() {
        return new SandboxSessionStateEnvelope(
            SandboxSessionStateVersions.CURRENT,
            "docker",
            true,
            Map.of("root", "/workspace"),
            Map.of("type", "snapshot", "id", "snap-1"),
            "sha256:abc",
            "v1",
            true,
            Map.of("8080", new ExposedPortEndpoint("127.0.0.1", 49153)),
            Map.of("environment", Map.of("HOME", "/workspace"))
        );
    }

    @Test
    void envelopeRoundTripsThroughJson() {
        SandboxSessionStateEnvelope original = envelope();
        SandboxSessionStateEnvelope restored =
            SandboxSessionStateEnvelope.fromJson(original.toJson());

        assertEquals(original, restored);
        assertEquals("client", original.toJson().get("environmentPreparation"));
    }

    @Test
    void envelopeOmitsAbsentOptionals() {
        SandboxSessionStateEnvelope minimal = SandboxSessionStateEnvelope.of(
            "unix-local", Map.of(), Map.of()
        );
        Map<String, Object> json = minimal.toJson();

        assertFalse(json.containsKey("environmentPreparation"));
        assertFalse(json.containsKey("snapshot"));
        assertFalse(json.containsKey("exposedPorts"));
        assertEquals(Boolean.FALSE, json.get("workspaceReady"));
    }

    @Test
    void unsupportedVersionIsRejectedOnBothPaths() {
        assertThrows(IllegalArgumentException.class, () -> SandboxSessionStateVersions.requireSupported(7, "test"));

        Map<String, Object> json = new LinkedHashMap<>();
        json.put("version", 99);
        json.put("backendId", "docker");
        assertThrows(
            IllegalArgumentException.class,
            () -> SandboxSessionStateEnvelope.fromJson(json)
        );
    }

    @Test
    void envelopeRequiresBackendIdAndNumericVersion() {
        Map<String, Object> missingBackend = new LinkedHashMap<>();
        missingBackend.put("version", 6);
        assertThrows(
            IllegalArgumentException.class,
            () -> SandboxSessionStateEnvelope.fromJson(missingBackend)
        );

        Map<String, Object> badVersion = new LinkedHashMap<>();
        badVersion.put("version", "6");
        badVersion.put("backendId", "docker");
        assertThrows(
            IllegalArgumentException.class,
            () -> SandboxSessionStateEnvelope.fromJson(badVersion)
        );
    }

    @Test
    void exposedPortEndpointRoundTripsExtraFields() {
        ExposedPortEndpoint endpoint = ExposedPortEndpoint.fromJson(Map.of(
            "host", "127.0.0.1",
            "port", 49153,
            "tls", false,
            "protocol", "http",
            "custom", "keep-me"
        ));

        assertEquals("127.0.0.1", endpoint.host());
        assertEquals(49153, endpoint.port());
        assertEquals(Boolean.FALSE, endpoint.tls());
        assertEquals("keep-me", endpoint.extra().get("custom"));
        assertEquals("keep-me", endpoint.toJson().get("custom"));
    }

    @Test
    void exposedPortEndpointRejectsBadPort() {
        assertThrows(
            IllegalArgumentException.class,
            () -> ExposedPortEndpoint.fromJson(Map.of("host", "127.0.0.1", "port", 0))
        );
        assertThrows(
            IllegalArgumentException.class,
            () -> ExposedPortEndpoint.fromJson(Map.of("host", "127.0.0.1", "port", 70000))
        );
        assertThrows(
            IllegalArgumentException.class,
            () -> ExposedPortEndpoint.fromJson(Map.of("port", 8080))
        );
    }

    @Test
    void serializedStateRoundTripsIncludingPerAgentEntries() {
        SerializedSessionEntry entry = new SerializedSessionEntry(
            "docker", "agent-1", "researcher", envelope(), true, false, false
        );
        SerializedSandboxState state = new SerializedSandboxState(
            "docker", "agent-1", "researcher", envelope(), Map.of("agent-1", entry)
        );

        SerializedSandboxState restored = SerializedSandboxState.fromJson(state.toJson());

        assertEquals(state, restored);
        assertTrue(restored.sessionsByAgent().get("agent-1").preservedOwnedSession());
        assertFalse(restored.sessionsByAgent().get("agent-1").requiresFreshCreation());
        assertEquals("researcher", restored.currentAgentName());
    }

    @Test
    void entryFlagsAreOmittedWhenFalse() {
        SerializedSessionEntry entry = new SerializedSessionEntry(
            "docker", "agent-1", "researcher", envelope(), false, false, false
        );
        Map<String, Object> json = entry.toJson();

        assertFalse(json.containsKey("preservedOwnedSession"));
        assertFalse(json.containsKey("reuseLiveSession"));
        assertFalse(json.containsKey("requiresFreshCreation"));
    }

    @Test
    void entryRequiresAgentKey() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("backendId", "docker");
        json.put("sessionState", envelope().toJson());

        assertThrows(IllegalArgumentException.class, () -> SerializedSessionEntry.fromJson(json));
    }

    @Test
    void stateRejectsNonObjectSessionEntry() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("backendId", "docker");
        json.put("currentAgentKey", "agent-1");
        json.put("sessionState", envelope().toJson());
        json.put("sessionsByAgent", Map.of("agent-1", "not-an-object"));

        assertThrows(IllegalArgumentException.class, () -> SerializedSandboxState.fromJson(json));
    }

    @Test
    void snapshotFieldsSurviveRoundTrip() {
        SandboxSessionStateEnvelope restored =
            SandboxSessionStateEnvelope.fromJson(envelope().toJson());

        assertEquals("sha256:abc", restored.snapshotFingerprint());
        assertEquals("v1", restored.snapshotFingerprintVersion());
        assertNull(restored.exposedPorts().get("9999"));
        assertTrue(restored.workspaceReady());
    }
}
