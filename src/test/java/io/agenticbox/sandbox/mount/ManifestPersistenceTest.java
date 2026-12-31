package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Ports the durable parts of {@code sandboxes/shared/manifestPersistence.ts}. */
class ManifestPersistenceTest {

    private static final Entry EMPTY_DIR = DirEntry.of(Map.of());

    private static Manifest.Builder base() {
        return Manifest.builder().root("/workspace");
    }

    @Test
    void ephemeralAndResolverEnvironmentsAreDroppedFromPersistence() {
        Manifest manifest = base()
                .putEnvironment("PLAIN", "plain")
                .putEnvironment("SECRET", Environment.ephemeral("temp"))
                .putResolvedEnvironment("TOKEN", () -> "resolved")
                .build();
        Map<String, Environment> serialized = ManifestPersistence
                .serializeEnvironmentForPersistence(ManifestPersistence.State.of(manifest));

        assertEquals(Set.of("PLAIN"), serialized.keySet());
        assertEquals("plain", serialized.get("PLAIN").value());
        assertFalse(serialized.get("PLAIN").ephemeral());
    }

    @Test
    void runtimeValuesOverrideManifestValuesAndExtraRuntimeKeysAreKept() {
        Manifest manifest = base().putEnvironment("A", "manifest-a").build();
        var state = new ManifestPersistence.State(manifest,
                Map.of("A", "runtime-a", "B", "runtime-b"));
        Map<String, String> sanitized = ManifestPersistence.sanitizeEnvironmentForPersistence(state);

        assertEquals("runtime-a", sanitized.get("A"));
        assertEquals("runtime-b", sanitized.get("B"));
    }

    @Test
    void runtimeKeysCollidingWithAnEphemeralKeyAreDropped() {
        Manifest manifest = base().putEnvironment("SECRET", Environment.ephemeral("temp")).build();
        var state = new ManifestPersistence.State(manifest, Map.of("SECRET", "leaked"));
        assertTrue(ManifestPersistence.sanitizeEnvironmentForPersistence(state).isEmpty());
    }

    @Test
    void mergeKeepsUnrelatedEntriesAndOverridesCollidingOnes() {
        Manifest base = base()
                .putEntry("a", EMPTY_DIR)
                .putEntry("b", EMPTY_DIR)
                .build();
        Manifest update = Manifest.builder()
                .putEntry("b", DirEntry.of(Map.of("nested", EMPTY_DIR)))
                .build();

        Manifest merged = ManifestPersistence.mergeManifestDelta(base, update);
        assertEquals(Set.of("a", "b"), merged.entries().keySet());
        assertTrue(((DirEntry) merged.entries().get("b")).children().containsKey("nested"));
        assertEquals("/workspace", merged.root());
    }

    @Test
    void mergeUnionsEnvironmentAndNamedSubjects() {
        Manifest base = base()
                .putEnvironment("A", "1")
                .users(List.of(SandboxUser.builder("alice").uid(1000).build()))
                .build();
        Manifest update = Manifest.builder()
                .putEnvironment("B", "2")
                .users(List.of(SandboxUser.builder("bob").uid(1001).build()))
                .build();

        Manifest merged = ManifestPersistence.mergeManifestDelta(base, update);
        assertEquals(Set.of("A", "B"), merged.environment().keySet());
        assertEquals(List.of("alice", "bob"),
                merged.users().stream().map(SandboxUser::name).toList());
    }

    @Test
    void mergeReplacesGrantsByPath() {
        Manifest base = base()
                .extraPathGrants(List.of(new SandboxPathGrantInit("/data", "/host/old", false, "")))
                .build();
        Manifest update = Manifest.builder()
                .extraPathGrants(List.of(new SandboxPathGrantInit("/data", "/host/new", true, "")))
                .build();

        Manifest merged = ManifestPersistence.mergeManifestDelta(base, update);
        assertEquals(1, merged.extraPathGrants().size());
        SandboxPathGrant grant = merged.extraPathGrants().get(0);
        assertEquals("/host/new", grant.hostPath());
        assertTrue(grant.readOnly());
    }

    @Test
    void onlyACustomAllowlistReplacesTheBaseOne() {
        Manifest base = base().remoteMountCommandAllowlist(List.of("ls")).build();
        Manifest unchanged = ManifestPersistence.mergeManifestDelta(base, Manifest.builder().build());
        assertEquals(List.of("ls"), unchanged.remoteMountCommandAllowlist());

        Manifest replaced = ManifestPersistence.mergeManifestDelta(base,
                Manifest.builder().remoteMountCommandAllowlist(List.of("cat", "wc")).build());
        assertEquals(List.of("cat", "wc"), replaced.remoteMountCommandAllowlist());
    }

    @Test
    void entryDeltaAddsOneEntryWithoutTouchingOthers() {
        Manifest base = base().putEntry("a", EMPTY_DIR).build();
        Manifest merged = ManifestPersistence.mergeManifestEntryDelta(base, "b", EMPTY_DIR);
        assertEquals(Set.of("a", "b"), merged.entries().keySet());
    }

    @Test
    void redactionMetadataRecordsGrantsThatKeptTheirHostPath() {
        Manifest manifest = base()
                .extraPathGrants(List.of(
                        new SandboxPathGrantInit("/kept", "/host/kept", false, ""),
                        new SandboxPathGrantInit("/redacted", "", false, "")))
                .build();
        Map<String, Object> metadata = ManifestPersistence
                .serializeHostPathGrantRedactionMetadata(manifest, Set.of("/already"));
        assertEquals(List.of("/already", "/kept"),
                metadata.get(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY));
    }

    @Test
    void redactionMetadataIsEmptyWhenNothingWasRedacted() {
        Manifest manifest = base().extraPathGrants(List.of()).build();
        assertTrue(ManifestPersistence.serializeHostPathGrantRedactionMetadata(manifest, Set.of())
                .isEmpty());
    }

    @Test
    void redactionMetadataRoundTripsAndIgnoresBadShapes() {
        Map<String, Object> metadata = Map.of(
                PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY, List.of("/a", 7, "/b"));
        assertEquals(List.of("/a", "/b"),
                ManifestPersistence.deserializeHostPathGrantRedactionMetadata(metadata));
        assertTrue(ManifestPersistence.deserializeHostPathGrantRedactionMetadata(null).isEmpty());
        assertTrue(ManifestPersistence.deserializeHostPathGrantRedactionMetadata(
                Map.of(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY, "nope")).isEmpty());
    }

    @Test
    void mergeRequiresBothManifests() {
        assertThrows(NullPointerException.class,
                () -> ManifestPersistence.mergeManifestDelta(null, Manifest.builder().build()));
        assertThrows(NullPointerException.class,
                () -> ManifestPersistence.mergeManifestDelta(Manifest.builder().build(), null));
    }

    @Test
    void sanitizingAReadOnlyRecordLeavesTheInputUntouched() {
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("type", "mount");
        data.put("mountStrategy", java.util.Collections.unmodifiableMap(
            java.util.Map.of("type", "in_container")));
        data.put("accessKeyId", "AKIAEXAMPLE");
        java.util.Map<String, Object> entries = java.util.Collections.unmodifiableMap(
            java.util.Map.of("data", java.util.Collections.unmodifiableMap(data)));
        java.util.Map<String, Object> record = java.util.Collections.unmodifiableMap(
            java.util.Map.of("entries", entries));

        MountCredentialSanitizer.SanitizeResult result = MountCredentialSanitizer.sanitizeRecord(record);

        assertEquals(List.of("data"), result.credentialPaths());
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> sanitized =
            (java.util.Map<String, Object>) result.record().get("entries");
        assertFalse(((java.util.Map<?, ?>) sanitized.get("data")).containsKey("accessKeyId"));
        assertTrue(((java.util.Map<?, ?>) record.get("entries")).get("data") instanceof java.util.Map<?, ?>
            && ((java.util.Map<?, ?>) ((java.util.Map<?, ?>) record.get("entries")).get("data"))
                .containsKey("accessKeyId"),
            "redaction copies instead of mutating the caller's map");
    }

}
