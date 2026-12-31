package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionState;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Mirrors {@code deserializeSandboxSessionStateEntry} in {@code runtime/sessionState.ts}. */
class SandboxSessionStateDeserializerTest {

    private static class StubClient implements SandboxClient {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class DockerClient implements SandboxClient {
        @Override
        public String backendId() {
            return "docker";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class ClientPreparedClient implements SandboxClient {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public String environmentPreparation() {
            return "client";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static Map<String, Object> manifestRecord(Map<String, Object> entries) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("version", 1);
        record.put("root", "/workspace");
        record.put("entries", entries);
        return record;
    }

    private static SerializedSessionEntry entry(
        String backendId, Map<String, Object> manifest, Map<String, Object> providerState) {
        SandboxSessionStateEnvelope envelope = SandboxSessionStateEnvelope.of(
            backendId, manifest, providerState);
        return new SerializedSessionEntry(backendId, "writer", "writer", envelope, true, true, false);
    }

    private static SandboxSessionState stateFromManifest(Manifest manifest, Map<String, String> environment) {
        return new SandboxSessionState.Plain(manifest, null, null, null, true, environment, Map.of());
    }

    @Test
    void nothingPersistedYieldsNothing() {
        Optional<SandboxSessionState> restored = SandboxSessionStateDeserializer.deserialize(
            new StubClient(), null, null, false, providerState -> {
                throw new AssertionError("the client must not be asked");
            });

        assertTrue(restored.isEmpty());
    }

    @Test
    void aForeignBackendEntryIsRefused() {
        SerializedSessionEntry persisted = entry(
            "other", manifestRecord(Map.of()), Map.of());

        UserError refused = assertThrows(UserError.class,
            () -> SandboxSessionStateDeserializer.deserialize(
                new StubClient(), persisted, null, false, providerState -> null));

        assertTrue(refused.getMessage().contains(
            "RunState sandbox backend does not match the configured sandbox client."));
    }

    @Test
    void dockerWithoutATrustedManifestIsRefused() {
        SerializedSessionEntry persisted = entry(
            "docker", manifestRecord(Map.of()), Map.of());

        UserError refused = assertThrows(UserError.class,
            () -> SandboxSessionStateDeserializer.deserialize(
                new DockerClient(), persisted, null, false, providerState -> null));

        assertTrue(refused.getMessage().contains(
            "Docker RunState resume requires a current trusted manifest"));
    }

    @Test
    void inContainerMountsCannotBeResumed() {
        Map<String, Object> mount = new LinkedHashMap<>();
        mount.put("type", "mount");
        mount.put("mountStrategy", Map.of("type", "in_container"));
        SerializedSessionEntry persisted = entry(
            "stub", manifestRecord(Map.of("data", mount)), Map.of());

        SandboxMountError refused = assertThrows(SandboxMountError.class,
            () -> SandboxSessionStateDeserializer.deserialize(
                new StubClient(), persisted, Manifest.builder().root("/workspace").build(), false,
                providerState -> null));

        assertTrue(refused.getMessage().contains("cannot be resumed safely"),
            "an in-container mount needs helpers recreated from current trusted configuration");
    }

    @Test
    void clientOwnedPreparationNeedsATrustedManifest() {
        SandboxSessionStateEnvelope envelope = new SandboxSessionStateEnvelope(
            io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT, "stub", true,
            manifestRecord(Map.of()), null, null, null, true, Map.of(), Map.of());
        SerializedSessionEntry persisted = new SerializedSessionEntry(
            "stub", "writer", "writer", envelope, true, true, false);

        UserError refused = assertThrows(UserError.class,
            () -> SandboxSessionStateDeserializer.deserialize(
                new ClientPreparedClient(), persisted, null, false, providerState -> null));

        assertTrue(refused.getMessage().contains(
            "Client-owned environment preparation requires a current trusted manifest"));
    }

    @Test
    void theProviderSeesTheSdkEnvelopeFields() {
        List<Map<String, Object>> handed = new ArrayList<>();
        SandboxSessionStateEnvelope envelope = new SandboxSessionStateEnvelope(
            io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT, "stub", false,
            manifestRecord(Map.of()), null, null, null, true, Map.of(),
            Map.of("sessionId", "abc", "workspaceReady", false));
        SerializedSessionEntry persisted = new SerializedSessionEntry(
            "stub", "writer", "writer", envelope, true, true, false);

        SandboxSessionState restored = SandboxSessionStateDeserializer.deserialize(
            new StubClient(), persisted, Manifest.builder().root("/workspace").build(), false,
            providerState -> {
                handed.add(providerState);
                return stateFromManifest(Manifest.builder().root("/workspace").build(), Map.of());
            }).orElseThrow();

        Map<String, Object> providerState = handed.get(0);
        assertEquals("abc", providerState.get("sessionId"), "backend-private state is kept");
        assertEquals(Boolean.TRUE, providerState.get("workspaceReady"),
            "the envelope's own field wins over a stale copy");
        assertTrue(providerState.containsKey("manifest"));
        assertFalse(providerState.containsKey("snapshot"), "an absent snapshot is not invented");
        assertEquals("/workspace", restored.manifest().root(),
            "the rebuilt state keeps the persisted topology");
    }

    @Test
    void theTrustedEnvironmentWinsOverThePersistedCopy() {
        SerializedSessionEntry persisted = entry(
            "stub", manifestRecord(Map.of()),
            Map.of("environment", Map.of("TOKEN", "stale")));
        Manifest trusted = Manifest.builder().root("/workspace")
            .putEnvironment("TOKEN", "fresh").build();

        SandboxSessionState restored = SandboxSessionStateDeserializer.deserialize(
            new StubClient(), persisted, trusted, false,
            providerState -> stateFromManifest(trusted, Map.of("TOKEN", "stale"))).orElseThrow();

        assertEquals("fresh", restored.environment().get("TOKEN"),
            "a persisted value must not override the current trusted manifest");
    }

    @Test
    void dockerDropsThePersistedSessionIdentity() {
        List<Map<String, Object>> handed = new ArrayList<>();
        SerializedSessionEntry persisted = entry(
            "docker", manifestRecord(Map.of()),
            Map.of("sessionId", "abc", "sessionIdentity", "stale-identity"));
        Manifest trusted = Manifest.builder().root("/workspace").build();

        SandboxSessionStateDeserializer.deserialize(
            new DockerClient(), persisted, trusted, false,
            providerState -> {
                handed.add(providerState);
                return stateFromManifest(trusted, Map.of());
            });

        assertFalse(handed.get(0).containsKey("sessionIdentity"),
            "docker re-resolves its own identity; a persisted one is stale by definition");
    }
}
