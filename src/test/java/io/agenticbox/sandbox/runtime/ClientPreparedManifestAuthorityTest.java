package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.InContainerMountStrategy;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Client-prepared manifests only get authority from the trusted manifest. */
class ClientPreparedManifestAuthorityTest {

    private static Manifest mountManifest(String root, String envValue, String hostPath) {
        Map<String, io.agenticbox.sandbox.entries.Entry> entries = new LinkedHashMap<>();
        entries.put("data", new MountEntry(EntryCommon.empty(), "/var/data", "/workspace/data", false,
            InContainerMountStrategy.of().toMountStrategy(), null, Map.of(), Map.of()));
        return Manifest.builder()
            .root(root)
            .entries(entries)
            .environment(Map.of("API_KEY", Environment.of(envValue)))
            .extraPathGrants(List.of(
                SandboxPathGrantInit.builder("/opt/lib").hostPath(hostPath).readOnly(true).build()))
            .build();
    }

    @Test
    void environmentAndGrantsComeFromTheTrustedManifest() {
        Manifest provider = mountManifest("/workspace", "provider-value", "/provider/lib");
        Manifest trusted = mountManifest("/workspace", "trusted-value", "/trusted/lib");

        Manifest merged = ResumeManifestVerifier.mergeClientPreparedManifestAuthority(provider, trusted);

        assertEquals("trusted-value", merged.resolveEnvironment(Map.of()).get("API_KEY"));
        assertEquals("/trusted/lib", merged.extraPathGrants().get(0).hostPath());
        assertTrue(merged.entries().containsKey("data"), "topology still comes from the provider");
    }

    @Test
    void exposurePolicyComesFromTheTrustedManifest() {
        Manifest provider = mountManifest("/workspace", "v", "/p");
        Manifest trusted = mountManifest("/workspace", "v", "/p");
        trusted.withInContainerMountCredentialExposureAcknowledged("/workspace/data");

        Manifest merged = ResumeManifestVerifier.mergeClientPreparedManifestAuthority(provider, trusted);

        assertTrue(merged.acknowledgesInContainerMountCredentialExposure("/workspace/data",
            "mount_scoped"));
        assertFalse(merged.acknowledgesInContainerMountCredentialExposure("/workspace/data", "broad"));
    }

    @Test
    void aPolicyIsDroppedWhenTheSourceHasNone() {
        Manifest target = mountManifest("/workspace", "v", "/p");
        target.withInContainerMountCredentialExposureAcknowledged("/workspace/data")
            .withInContainerMountBroadCredentialExposureAcknowledged("/workspace/data");

        LiveMountAuthority.replaceMountCredentialExposurePolicy(target, mountManifest("/workspace", "v", "/p"));

        assertFalse(target.acknowledgesInContainerMountCredentialExposure("/workspace/data",
            "mount_scoped"));
        assertFalse(target.acknowledgesInContainerMountCredentialExposure("/workspace/data", "broad"));
        assertTrue(target.inContainerMountCredentialExposurePolicy().isEmpty());
    }

    @Test
    void aPolicyIsReplacedNotMerged() {
        Manifest target = mountManifest("/workspace", "v", "/p");
        target.withInContainerMountBroadCredentialExposureAcknowledged("/workspace/data");
        Manifest source = mountManifest("/workspace", "v", "/p");
        source.withInContainerMountCredentialExposureAcknowledged("/workspace/data");

        LiveMountAuthority.replaceMountCredentialExposurePolicy(target, source);

        assertTrue(target.acknowledgesInContainerMountCredentialExposure("/workspace/data",
            "mount_scoped"));
        assertFalse(target.acknowledgesInContainerMountCredentialExposure("/workspace/data", "broad"),
            "the replaced policy must not keep the target's stale broad acknowledgement");
    }

    @Test
    void differingGrantAuthorityDoesNotMatch() {
        Manifest provider = mountManifest("/workspace", "v", "/p");

        assertFalse(ResumeManifestVerifier.clientPreparedManifestAuthoritiesMatch(provider,
            mountManifest("/workspace", "v", "/a"), mountManifest("/workspace", "v", "/b")));
    }

    @Test
    void differingResolversDoNotMatch() {
        Manifest provider = mountManifest("/workspace", "v", "/p");
        Manifest resolved = Manifest.builder()
            .root("/workspace")
            .environment(Map.of("API_KEY", Environment.resolved(() -> "v")))
            .build();

        assertFalse(ResumeManifestVerifier.clientPreparedManifestAuthoritiesMatch(provider,
            mountManifest("/workspace", "v", "/p"), resolved));
    }

    @Test
    void identicalAuthorityMatchesDespiteDifferentProviderValues() {
        Manifest left = mountManifest("/workspace", "shared-value", "/shared");
        Manifest right = mountManifest("/workspace", "shared-value", "/shared");
        Manifest provider = mountManifest("/workspace", "provider", "/ignored");

        assertTrue(ResumeManifestVerifier.clientPreparedManifestAuthoritiesMatch(provider, left, right));
    }

    @Test
    void differingExposurePolicyDoesNotMatch() {
        Manifest provider = mountManifest("/workspace", "v", "/p");
        Manifest acknowledged = mountManifest("/workspace", "v", "/p");
        acknowledged.withInContainerMountCredentialExposureAcknowledged("/workspace/data");

        assertFalse(ResumeManifestVerifier.clientPreparedManifestAuthoritiesMatch(provider,
            acknowledged, mountManifest("/workspace", "v", "/p")));
    }
}
