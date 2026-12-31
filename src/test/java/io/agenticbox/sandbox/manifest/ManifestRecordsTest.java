package io.agenticbox.sandbox.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.entries.GitRepoEntry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxMountConfigError;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Manifest persistence: record shape, credential stripping, and round-trip fidelity. */
class ManifestRecordsTest {

    private static Manifest sampleManifest() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("src", DirEntry.of(Map.of(
            "main.py", FileEntry.of("print('hi')"))));
        entries.put("data", LocalDirEntry.of("/host/data"));
        entries.put("repo", new GitRepoEntry(EntryCommon.empty(), "github.com", "acme/repo", "main", null));
        entries.put("bucket", new S3MountEntry(EntryCommon.empty(), "s3://bucket", "/mnt/bucket", true,
            new MountStrategy("in_container", Map.of()), "bucket", "prefix", "us-east-1", null, "aws",
            "AKIA", "secret", null));
        entries.put("cache", new MountEntry(EntryCommon.empty(), "/host/cache", "/cache", false,
            new MountStrategy("local_bind", Map.of()), "local", Map.of(), Map.of()));
        return Manifest.builder()
            .version(2)
            .root("/workspace")
            .entries(entries)
            .putEnvironment("PLAIN", "value")
            .putEnvironment("SECRET", Environment.ephemeral("tok"))
            .users(List.of(SandboxUser.builder("alice").uid(1000).gid(1000).build()))
            .groups(List.of(SandboxGroup.builder("dev").gid(1000).build()))
            .extraPathGrants(List.of(
                SandboxPathGrantInit.builder("/opt/lib").hostPath("/host/lib").readOnly(true).build()))
            .remoteMountCommandAllowlist(List.of("rclone"))
            .build();
    }

    /** Recursively makes a record read-only, the way a JSON parser or a caller fixture may hand it over. */
    private static Object freeze(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new java.util.LinkedHashMap<>();
            map.forEach((key, item) -> copy.put(key, freeze(item)));
            return java.util.Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new java.util.ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(freeze(item));
            }
            return java.util.Collections.unmodifiableList(copy);
        }
        return value;
    }

    @Test
    void aReadOnlyRecordDeserializesWithoutMutatingTheCallersMaps() {
        @SuppressWarnings("unchecked")
        Map<String, Object> frozen =
            (Map<String, Object>) freeze(ManifestRecords.serialize(sampleManifest()).record());

        Manifest restored = ManifestRecords.deserialize(frozen);

        assertEquals("/workspace", restored.root());
        assertTrue(restored.entries().get("bucket") instanceof S3MountEntry,
            "a read-only input is copied before credential fields are deleted");
        assertNull(((S3MountEntry) restored.entries().get("bucket")).accessKeyId());
    }

    @Test
    void serializesTheStableManifestShape() {
        ManifestRecords.SerializedManifest serialized = ManifestRecords.serialize(sampleManifest());
        Map<String, Object> record = serialized.record();

        assertEquals(2, record.get("version"));
        assertEquals("/workspace", record.get("root"));
        assertTrue(record.get("entries") instanceof Map);
        assertTrue(((Map<?, ?>) record.get("environment")).containsKey("PLAIN"));
        assertEquals(List.of("rclone"), record.get("remoteMountCommandAllowlist"));
    }

    @Test
    void credentialsAreStrippedAndReported() {
        ManifestRecords.SerializedManifest serialized = ManifestRecords.serialize(sampleManifest());
        Map<?, ?> bucket = (Map<?, ?>) ((Map<?, ?>) serialized.record().get("entries")).get("bucket");

        assertFalse(bucket.containsKey("accessKeyId"), bucket.toString());
        assertFalse(bucket.containsKey("secretAccessKey"), bucket.toString());
        assertEquals("bucket", bucket.get("bucket"));
        assertEquals(List.of("bucket"), serialized.credentialPaths());
    }

    @Test
    void hostPathsOfGrantsAreNotPersisted() {
        ManifestRecords.SerializedManifest serialized = ManifestRecords.serialize(sampleManifest());
        Map<?, ?> grant = (Map<?, ?>) ((List<?>) serialized.record().get("extraPathGrants")).get(0);

        assertEquals("/opt/lib", grant.get("path"));
        assertFalse(grant.containsKey("hostPath"), grant.toString());
    }

    @Test
    void resolverBackedEnvironmentIsNotPersisted() {
        Manifest manifest = Manifest.builder()
            .root("/workspace")
            .putResolvedEnvironment("SECRET", () -> "resolved")
            .putEnvironment("PLAIN", "value")
            .build();

        Map<?, ?> environment = (Map<?, ?>) ManifestRecords.serialize(manifest).record().get("environment");

        assertTrue(environment.containsKey("PLAIN"));
        assertFalse(environment.containsKey("SECRET"));
    }

    @Test
    void roundTripKeepsEntriesAndMarksPersistedTopology() {
        Manifest original = sampleManifest();
        Manifest restored = ManifestRecords.deserialize(
            new LinkedHashMap<>(ManifestRecords.serialize(original).record()));

        assertEquals(original.root(), restored.root());
        assertEquals(original.version(), restored.version());
        assertEquals(Set.copyOf(original.entries().keySet()), Set.copyOf(restored.entries().keySet()));
        assertTrue(restored.entries().get("src") instanceof DirEntry);
        assertTrue(restored.entries().get("data") instanceof LocalDirEntry);
        assertTrue(restored.entries().get("repo") instanceof GitRepoEntry);
        assertTrue(restored.entries().get("bucket") instanceof S3MountEntry);
        assertTrue(restored.entries().get("cache") instanceof MountEntry);
        assertEquals("main.py", ((DirEntry) restored.entries().get("src")).children().keySet().iterator().next());
        assertEquals("value", restored.environment().get("PLAIN").value());
        assertEquals(1000, restored.users().get(0).uid());

        // Credentials were redacted, so the restored manifest is topology-only.
        S3MountEntry bucket = (S3MountEntry) restored.entries().get("bucket");
        assertNull(bucket.accessKeyId());
        assertThrows(io.agenticbox.sandbox.error.SandboxMountError.class,
            () -> LiveMountAuthority.rebindPersistedMountCredentials(restored, null, Set.of()));
        // A record that was already stripped cannot report which paths were stripped: the paths come
        // from the redaction metadata the runtime keeps beside the state, not from the record itself.
        assertEquals(List.of(), LiveMountAuthority.pendingMountCredentialPaths(restored));
    }

    @Test
    void rebindUsesThePendingCredentialPathsFromPersistence() {
        // A record that still carries credentials is the case TS strips while reading; the paths it
        // stripped become pending credential paths for the rebind.
        Map<String, Object> record = new LinkedHashMap<>(
            ManifestRecords.serialize(Manifest.builder().root("/workspace").build()).record());
        Map<String, Object> entries = new LinkedHashMap<>();
        Map<String, Object> bucket = new LinkedHashMap<>();
        bucket.put("type", "s3_mount");
        bucket.put("source", "s3://bucket");
        bucket.put("mountPath", "/mnt/bucket");
        bucket.put("bucket", "bucket");
        bucket.put("mountStrategy", Map.of("type", "in_container"));
        bucket.put("accessKeyId", "AKIA");
        bucket.put("secretAccessKey", "secret");
        entries.put("bucket", bucket);
        record.put("entries", entries);

        Manifest persisted = ManifestRecords.deserialize(record);
        Manifest trusted = Manifest.builder().root("/workspace").putEntry("bucket",
            new S3MountEntry(EntryCommon.empty(), "s3://bucket", "/mnt/bucket", false,
                new MountStrategy("in_container", Map.of()), "bucket", null, null, null, null,
                "AKIA", "secret", null)).build();
        assertEquals(List.of("bucket"), LiveMountAuthority.pendingMountCredentialPaths(persisted));

        Manifest rebound = LiveMountAuthority.rebindPersistedMountCredentials(persisted, trusted,
            Set.of());

        S3MountEntry reboundBucket = (S3MountEntry) rebound.entries().get("bucket");
        assertEquals("AKIA", reboundBucket.accessKeyId());
        assertEquals("secret", reboundBucket.secretAccessKey());
    }

    @Test
    void exposurePolicyKeysAreRefusedOnRead() {
        Map<String, Object> record = new LinkedHashMap<>(
            ManifestRecords.serialize(sampleManifest()).record());
        record.put("in_container_mount_broad_credential_exposure_acknowledged_paths", List.of("/data"));

        assertThrows(SandboxMountConfigError.class, () -> ManifestRecords.deserialize(record));
    }

    @Test
    void unknownEntryTypesAreRejected() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("root", "/workspace");
        record.put("entries", Map.of("weird", Map.of("type", "quantum_mount")));

        SandboxMountConfigError error = assertThrows(SandboxMountConfigError.class,
            () -> ManifestRecords.deserialize(record));
        assertTrue(error.getMessage().contains("unsupported persisted manifest entry type"),
            error.getMessage());
    }

    @Test
    void deserializingAnEmptyRecordYieldsTheDefaultManifest() {
        Manifest manifest = ManifestRecords.deserialize(Map.of());

        assertEquals("/workspace", manifest.root());
        assertTrue(manifest.entries().isEmpty());
        assertTrue(manifest.extraPathGrants().isEmpty());
    }

    @Test
    void mountFieldsSurviveTheRoundTrip() {
        MountEntry mount = new MountEntry(EntryCommon.empty(), "s3://bucket", "/data", false,
            new MountStrategy("in_container", Map.of("pattern", Map.of("type", "rclone"))),
            "s3", Map.of("custom", "value"), Map.of("accessKeyId", "AKIA"));
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("data", mount).build();

        ManifestRecords.SerializedManifest serialized = ManifestRecords.serialize(manifest);
        assertTrue(serialized.credentialPaths().contains("data"));
        Manifest restored = ManifestRecords.deserialize(new LinkedHashMap<>(serialized.record()));
        MountEntry restoredMount = (MountEntry) restored.entries().get("data");

        // A generic mount with an in-container strategy carries provider authority in `source` and
        // `config`; both are stripped and must come back from the trusted manifest.
        assertNull(restoredMount.source());
        assertTrue(restoredMount.config().isEmpty());
        assertNull(restoredMount.field("accessKeyId"));
        assertEquals("/data", restoredMount.mountPath());
        assertEquals("in_container", restoredMount.mountStrategy().type());
        assertEquals("s3", restoredMount.provider());

        // A generic mount whose strategy is in-container and that still carries config is opaque
        // authority: it cannot be revalidated after persistence, so resume must refuse rather than
        // guess. (Typed mounts such as s3_mount are the resumable case: see the rebind test above.)
        assertThrows(io.agenticbox.sandbox.error.SandboxMountError.class,
            () -> LiveMountAuthority.rebindPersistedMountCredentials(restored, manifest, Set.of()));
        assertTrue(MountCredentialSanitizer.sanitizeRecord(Map.of()).credentialPaths().isEmpty());
    }
}
