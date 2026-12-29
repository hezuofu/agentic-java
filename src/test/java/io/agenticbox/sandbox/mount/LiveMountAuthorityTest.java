package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.R2MountEntry;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Live mount authority: identity registries, topology guards, and credential rebinding. */
class LiveMountAuthorityTest {

    private static S3MountEntry s3(String accessKey, String secret) {
        return new S3MountEntry(EntryCommon.empty(), "s3://bucket", "/data", false,
            new MountStrategy("in_container", Map.of()), "bucket", null, "us-east-1", null, "aws",
            accessKey, secret, null);
    }

    private static R2MountEntry r2(String accessKey, String secret) {
        return new R2MountEntry(EntryCommon.empty(), "r2://bucket", "/r2", false,
            new MountStrategy("in_container", Map.of()), "bucket", null, "account", null,
            accessKey, secret);
    }

    private static Manifest manifest(String root, Map<String, Entry> entries) {
        return Manifest.builder().root(root).entries(entries).build();
    }

    private static Manifest s3Manifest(String accessKey, String secret) {
        return manifest("/workspace", Map.of("data", s3(accessKey, secret)));
    }

    @Test
    void projectsTypedMountsIntoTheirRecordShape() {
        Map<String, Object> record = MountEntryRecords.toRecord(s3("AKIA", "secret"));

        assertEquals("s3_mount", record.get("type"));
        assertEquals("s3://bucket", record.get("source"));
        assertEquals("/data", record.get("mountPath"));
        assertEquals("AKIA", record.get("accessKeyId"));
        assertEquals("secret", record.get("secretAccessKey"));
        assertEquals(Boolean.FALSE, record.get("readOnly"));
        assertEquals("in_container", ((Map<?, ?>) record.get("mountStrategy")).get("type"));
        assertEquals(2, MountCredentialFields.configuredFields(record).size());
    }

    @Test
    void nonMountEntriesProjectToNothing() {
        Entry dir = DirEntry.of(Map.of());
        assertTrue(MountEntryRecords.toRecord(dir).isEmpty());
        assertFalse(MountEntryRecords.isMount(dir));
    }

    @Test
    void rotatedCredentialsKeepTheTopologyStable() {
        Manifest before = s3Manifest("old-key", "old-secret");
        Manifest after = s3Manifest("new-key", "new-secret");

        // Credential rotation must not look like a topology change.
        LiveMountAuthority.assertExistingMountTopologyPreserved(before, after);
    }

    @Test
    void removingOrReplacingAMountIsRejected() {
        Manifest current = manifest("/workspace",
            Map.of("data", s3("k", "s"), "extra", r2("rk", "rs")));
        Manifest removed = manifest("/workspace", Map.of("data", s3("k", "s")));
        Manifest replaced = manifest("/workspace",
            Map.of("data", s3("k", "s"),
                "extra", new R2MountEntry(EntryCommon.empty(), "r2://bucket", "/other", false,
                    new MountStrategy("in_container", Map.of()), "bucket", null, "account", null,
                    "rk", "rs")));

        SandboxMountError removal = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.assertExistingMountTopologyPreserved(current, removed));
        assertTrue(removal.getMessage().contains("extra"), removal.getMessage());

        SandboxMountError replacement = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.assertExistingMountTopologyPreserved(current, replaced));
        assertTrue(replacement.getMessage().contains("extra"), replacement.getMessage());
    }

    @Test
    void movingTheRootIsRejected() {
        Manifest current = s3Manifest("k", "s");
        Manifest moved = Manifest.builder().root("/other")
            .entries(Map.of("data", s3("k", "s"))).build();

        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.assertExistingMountTopologyPreserved(current, moved));
        assertTrue(error.getMessage().contains("cannot be removed or replaced"));
    }

    @Test
    void liveCredentialAuthorityMatchesOnlyForTheSameCredentials() {
        Manifest live = s3Manifest("k", "s");
        LiveMountAuthority.captureLiveMountCredentialAuthority(live, Map.of());

        assertTrue(LiveMountAuthority.liveMountCredentialAuthorityMatches(live, s3Manifest("k", "s")));
        assertFalse(LiveMountAuthority.liveMountCredentialAuthorityMatches(live, s3Manifest("k2", "s")));
    }

    @Test
    void credentialAuthorityIsRememberedSeparatelyFromTheManifest() {
        Manifest live = s3Manifest("live-key", "live-secret");
        LiveMountAuthority.captureLiveMountCredentialAuthority(live, Map.of());
        Manifest rebuilt = s3Manifest("other-key", "other-secret");

        LiveMountAuthority.recordLiveMountCredentialAuthority(rebuilt, live);

        // The captured authority travels with the clone, so comparison uses the live credentials.
        assertTrue(LiveMountAuthority.liveMountCredentialAuthorityMatches(rebuilt, s3Manifest(
            "live-key", "live-secret")));
        assertFalse(LiveMountAuthority.liveMountCredentialAuthorityMatches(rebuilt, s3Manifest(
            "other-key", "other-secret")));
    }

    @Test
    void environmentAuthorityTracksResolvedCredentialVariables() {
        Manifest live = s3Manifest(null, null);
        LiveMountAuthority.captureLiveMountCredentialAuthority(live,
            Map.of("AWS_ACCESS_KEY_ID", "AKIA", "AWS_SECRET_ACCESS_KEY", "s"));

        assertTrue(LiveMountAuthority.liveMountEnvironmentAuthorityMatches(live, s3Manifest(null, null),
            Map.of("AWS_ACCESS_KEY_ID", "AKIA", "AWS_SECRET_ACCESS_KEY", "s")));
        assertFalse(LiveMountAuthority.liveMountEnvironmentAuthorityMatches(live, s3Manifest(null, null),
            Map.of("AWS_ACCESS_KEY_ID", "OTHER", "AWS_SECRET_ACCESS_KEY", "s")));

        Manifest candidate = s3Manifest(null, null);
        assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.assertLiveMountEnvironmentAuthorityMatches(live, candidate,
                Map.of("AWS_ACCESS_KEY_ID", "OTHER")));
    }

    @Test
    void runtimeAuthorityIsPerKey() {
        Manifest live = s3Manifest("k", "s");
        LiveMountAuthority.captureLiveMountRuntimeAuthority(live, "s3", "sig-1");

        assertTrue(LiveMountAuthority.liveMountRuntimeAuthorityMatches(live, "s3", "sig-1"));
        assertFalse(LiveMountAuthority.liveMountRuntimeAuthorityMatches(live, "s3", "sig-2"));
        assertFalse(LiveMountAuthority.liveMountRuntimeAuthorityMatches(live, "r2", "sig-1"));

        Manifest clone = s3Manifest("k", "s");
        LiveMountAuthority.recordLiveMountCredentialAuthority(clone, live);
        assertTrue(LiveMountAuthority.liveMountRuntimeAuthorityMatches(clone, "s3", "sig-1"));
    }

    @Test
    void assertLiveCredentialAuthorityThrowsOnMismatch() {
        Manifest live = s3Manifest("k", "s");
        LiveMountAuthority.captureLiveMountCredentialAuthority(live, Map.of());

        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.assertLiveMountCredentialAuthorityMatches(live, s3Manifest("x", "y")));
        assertTrue(error.getMessage().contains("does not match the active session"));

        LiveMountAuthority.assertLiveMountCredentialAuthorityMatches(live, s3Manifest("k", "s"));
    }

    @Test
    void rebindReturnsUnchangedManifestWhenNothingWasPersisted() {
        Manifest persisted = manifest("/workspace", Map.of());
        assertSame(persisted,
            LiveMountAuthority.rebindPersistedMountCredentials(persisted, null, Set.of()));
    }

    @Test
    void rebindRequiresATrustedManifestOnceTopologyWasPersisted() {
        Manifest persisted = s3Manifest("k", "s");
        LiveMountAuthority.recordPersistedMountTopology(persisted);

        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.rebindPersistedMountCredentials(persisted, null, Set.of()));
        assertTrue(error.getMessage().contains("requires a current trusted manifest"));
    }

    @Test
    void rebindAdoptsTrustedCredentialsAtTheSameTopology() {
        Manifest persisted = s3Manifest(null, null);
        LiveMountAuthority.recordPersistedMountTopology(persisted);
        Manifest trusted = s3Manifest("fresh-key", "fresh-secret");

        Manifest rebound = LiveMountAuthority.rebindPersistedMountCredentials(persisted, trusted,
            Set.of("data"));

        assertTrue(LiveMountAuthority.isTrustedCredentialRebound(rebound));
        S3MountEntry entry = (S3MountEntry) rebound.entries().get("data");
        assertEquals("fresh-key", entry.accessKeyId());
        assertEquals("fresh-secret", entry.secretAccessKey());
        assertFalse(LiveMountAuthority.isTrustedCredentialRebound(persisted));
    }

    @Test
    void rebindRejectsMissingTopologyAndLostCredentialAuthority() {
        Manifest persisted = s3Manifest(null, null);
        LiveMountAuthority.recordPersistedMountTopology(persisted);

        Manifest withoutMount = manifest("/workspace", Map.of());
        SandboxMountError topology = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.rebindPersistedMountCredentials(persisted, withoutMount,
                Set.of("data")));
        assertTrue(topology.getMessage().contains("mount topology does not match"));

        Manifest trustedWithoutCredentials = s3Manifest(null, null);
        SandboxMountError credentials = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.rebindPersistedMountCredentials(persisted,
                trustedWithoutCredentials, Set.of("data")));
        assertTrue(credentials.getMessage().contains("no longer provides credential authority"));
    }

    @Test
    void rebindRejectsUnknownCredentialPaths() {
        Manifest persisted = s3Manifest(null, null);
        LiveMountAuthority.recordPersistedMountTopology(persisted);

        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> LiveMountAuthority.rebindPersistedMountCredentials(persisted, s3Manifest("k", "s"),
                Set.of("nope")));
        assertTrue(error.getMessage().contains("invalid path"));
    }

    @Test
    void forgetDropsEveryLayer() {
        Manifest live = s3Manifest("k", "s");
        LiveMountAuthority.captureLiveMountCredentialAuthority(live, Map.of("AWS_ACCESS_KEY_ID", "A"));
        LiveMountAuthority.captureLiveMountRuntimeAuthority(live, "s3", "sig");

        LiveMountAuthority.forget(live);

        assertFalse(LiveMountAuthority.liveMountRuntimeAuthorityMatches(live, "s3", "sig"));
        assertFalse(LiveMountAuthority.liveMountEnvironmentAuthorityMatches(live, s3Manifest("k", "s"),
            Map.of("AWS_ACCESS_KEY_ID", "A")));
    }
}
