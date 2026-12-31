package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.manifest.EnvValueReference;
import io.agenticbox.sandbox.manifest.EnvValueReferences;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateVersions;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Mirrors the entry guards of runtime/sessionState.ts. */
class SandboxSessionStateAssertionsTest {

    /**
     * A lookup reference whose secret never enters the record. Registering it per test keeps the
     * registry clean for the persistence tests that share the process.
     */
    private static final class SecretRef extends EnvValueReference {
        private final String secret;

        private SecretRef(String secret) {
            super(false, null);
            this.secret = secret;
        }

        @Override
        public String type() {
            return "secret_store";
        }

        @Override
        public Map<String, Object> serialize() {
            return Map.of("secret", secret);
        }

        @Override
        public String resolve() {
            return "value-of-" + secret;
        }
    }

    @AfterEach
    void clearRegistry() {
        EnvValueReferences.clear();
        registered = false;
    }

    private static boolean registered;

    private static void ensureRegistered() {
        if (registered) {
            return;
        }
        EnvValueReferences.register(SecretRef.class, "secret_store",
            payload -> new SecretRef((String) payload.get("secret")));
        registered = true;
    }

    private static final class StubClient implements SandboxClient {
        private final String preparation;

        StubClient(String preparation) {
            this.preparation = preparation;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public String environmentPreparation() {
            return preparation;
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static Map<String, Object> inContainerManifest() {
        Map<String, Object> strategy = new LinkedHashMap<>();
        strategy.put("type", "in_container");
        Map<String, Object> mount = new LinkedHashMap<>();
        mount.put("type", "mount");
        mount.put("mountPath", "/workspace/data");
        mount.put("mountStrategy", strategy);
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", mount);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("entries", entries);
        return manifest;
    }

    private static SandboxSessionStateEnvelope envelope(
        int version, String backendId, boolean clientPreparation, Map<String, Object> manifest,
        Map<String, Object> providerState) {
        return new SandboxSessionStateEnvelope(
            version, backendId, clientPreparation, manifest,
            null, null, null, false, Map.of(), providerState);
    }

    @Test
    void unsupportedVersionsNeverReachTheAssertion() {
        // The envelope constructor already refuses an unsupported version, so assertEnvelope's own
        // version check is defence for envelopes rebuilt from JSON rather than a path a caller hits.
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> envelope(99, "stub", false, Map.of(), Map.of()));
        assertTrue(error.getMessage().contains("unsupported sandbox session state version"));
        assertTrue(SandboxSessionStateVersions.isSupported(SandboxSessionStateVersions.CURRENT));
    }

    @Test
    void rejectsStateFromAnotherBackend() {
        SandboxSessionStateEnvelope docker =
            envelope(SandboxSessionStateVersions.CURRENT, "docker", false, Map.of(), Map.of());

        UserError error = assertThrows(UserError.class,
            () -> SandboxSessionStateAssertions.assertEnvelope(new StubClient(null), docker));
        assertTrue(error.getMessage().contains("does not match"));
    }

    @Test
    void rejectsAMismatchedEnvironmentPreparationMode() {
        SandboxSessionStateEnvelope clientOwned = envelope(
            SandboxSessionStateVersions.CURRENT, "stub", true, Map.of(), Map.of());

        UserError error = assertThrows(UserError.class,
            () -> SandboxSessionStateAssertions.assertEnvelope(new StubClient(null), clientOwned));
        assertTrue(error.getMessage().contains("environment preparation"));
    }

    @Test
    void clientOwnedStateRequiresTheCurrentVersion() {
        SandboxSessionStateEnvelope older = envelope(
            SandboxSessionStateVersions.CURRENT - 1, "stub", true, Map.of(), Map.of());

        UserError error = assertThrows(UserError.class,
            () -> SandboxSessionStateAssertions.assertEnvelope(new StubClient("client"), older));
        assertTrue(error.getMessage().contains("current sandbox session state version"));
    }

    @Test
    void matchingClientOwnedStateIsAccepted() {
        SandboxSessionStateEnvelope clientOwned = envelope(
            SandboxSessionStateVersions.CURRENT, "stub", true, Map.of(), Map.of());
        SandboxSessionStateAssertions.assertEnvelope(new StubClient("client"), clientOwned);
    }

    @Test
    void detectsEntriesThatMustNotBeResumed() {
        SerializedSessionEntry mounted = new SerializedSessionEntry(
            "stub", "writer", "writer",
            envelope(SandboxSessionStateVersions.CURRENT, "stub", false, inContainerManifest(), Map.of()),
            true, false, false);
        SerializedSessionEntry marked = new SerializedSessionEntry(
            "stub", "writer", "writer",
            envelope(SandboxSessionStateVersions.CURRENT, "stub", false, Map.of(),
                Map.of(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true)),
            true, false, false);
        SerializedSessionEntry plain = new SerializedSessionEntry(
            "stub", "writer", "writer",
            envelope(SandboxSessionStateVersions.CURRENT, "stub", false, Map.of(), Map.of()),
            true, false, false);

        assertTrue(SandboxSessionStateAssertions.entryHasInContainerMounts(mounted));
        assertTrue(SandboxSessionStateAssertions.entryRequiresFreshMountAuthority(mounted));
        assertFalse(SandboxSessionStateAssertions.entryHasInContainerMounts(marked));
        assertTrue(SandboxSessionStateAssertions.entryRequiresFreshMountAuthority(marked));
        assertFalse(SandboxSessionStateAssertions.entryRequiresFreshMountAuthority(plain));
    }

    @Test
    void entryForAgentFallsBackToTheCurrentAgent() {
        SandboxSessionStateEnvelope state = envelope(
            SandboxSessionStateVersions.CURRENT, "stub", false, Map.of(), Map.of());
        SerializedSandboxState serialized = new SerializedSandboxState(
            "stub", "writer", "writer", state, Map.of());

        SerializedSessionEntry entry = serialized.entryForAgent("writer").orElseThrow();
        assertEquals("stub", entry.backendId());
        assertEquals(state, entry.sessionState());
        assertFalse(entry.preservedOwnedSession(), "a synthesized entry claims no preservation");
        assertTrue(serialized.entryForAgent("other").isEmpty());
    }

    @Test
    void previousSessionsAreFilteredByBackend() {
        SandboxSessionStateEnvelope state = envelope(
            SandboxSessionStateVersions.CURRENT, "stub", false, Map.of(), Map.of());
        SerializedSandboxState serialized = new SerializedSandboxState(
            "stub", "writer", "writer", state, Map.of());

        assertEquals(Map.of("writer", serialized.entryForAgent("writer").orElseThrow()),
            serialized.previousSessionsByAgent("stub"));
        assertTrue(serialized.previousSessionsByAgent("docker").isEmpty());
    }

    @Test
    void persistedEnvironmentReferencesNeedATrustedManifest() {
        SandboxSessionStateEnvelope state = envelope(
            SandboxSessionStateVersions.CURRENT, "stub", false,
            persistedReferenceManifest(), Map.of());

        UserError error = assertThrows(UserError.class, () ->
            SandboxSessionStateAssertions.assertTrustedEnvironmentForPersistedReferences(
                state, null, true));
        assertTrue(error.getMessage().contains("requires a current trusted manifest"));
    }

    @Test
    void persistedEnvironmentReferencesMustStillExistInTheTrustedManifest() {
        SandboxSessionStateEnvelope state = envelope(
            SandboxSessionStateVersions.CURRENT, "stub", false,
            persistedReferenceManifest(), Map.of());
        Manifest drifted = Manifest.builder()
            .environment(Map.of("API_KEY", Environment.of("plain-value")))
            .build();

        UserError error = assertThrows(UserError.class, () ->
            SandboxSessionStateAssertions.assertTrustedEnvironmentForPersistedReferences(
                state, drifted, true));
        assertTrue(error.getMessage().contains("API_KEY"));
    }

    @Test
    void matchingReferenceInTheTrustedManifestIsAccepted() {
        SandboxSessionStateEnvelope state = envelope(
            SandboxSessionStateVersions.CURRENT, "stub", false,
            persistedReferenceManifest(), Map.of());
        Manifest trusted = Manifest.builder()
            .environment(Map.of("API_KEY", new SecretRef("api-key")))
            .build();

        SandboxSessionStateAssertions.assertTrustedEnvironmentForPersistedReferences(
            state, trusted, true);
        // A client-owned environment resolves the reference itself, so a drifted manifest is fine.
        SandboxSessionStateAssertions.assertTrustedEnvironmentForPersistedReferences(
            state, Manifest.builder().build(), false);
    }

    private static Map<String, Object> persistedReferenceManifest() {
        ensureRegistered();
        Manifest manifest = Manifest.builder()
            .environment(Map.of("API_KEY", new SecretRef("api-key")))
            .build();
        return new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
    }
}
