package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code manifestWithTrustedRuntimePolicies}: a created session keeps its own topology but
 * takes the caller's runtime policies.
 */
class TrustedRuntimePoliciesTest {

    private static Manifest sessionManifest() {
        return Manifest.builder()
            .root("/workspace")
            .putEntry("provider.txt", FileEntry.of("from the provider"))
            .putEnvironment("PROVIDER_ONLY", Environment.of("x"))
            .build();
    }

    private static Manifest trustedManifest() {
        return Manifest.builder()
            .root("/workspace")
            .putEntry("requested.txt", FileEntry.of("from the caller"))
            .putEnvironment("API_KEY", Environment.of("secret"))
            .remoteMountCommandAllowlist(List.of("git", "tar"))
            .build()
            .replaceInContainerMountCredentialExposurePolicy(
                Map.of("mount_scoped", Set.of("/workspace/data"), "broad", Set.of()));
    }

    @Test
    void theSessionKeepsItsOwnTopology() {
        Manifest merged = LiveMountAuthority.manifestWithTrustedRuntimePolicies(
            sessionManifest(), trustedManifest());

        assertTrue(merged.entries().containsKey("provider.txt"),
            "the provider's own entries describe what is actually mounted");
        assertFalse(merged.entries().containsKey("requested.txt"),
            "the caller's entries were already provisioned; re-adding them would invent state");
        assertEquals("/workspace", merged.root());
    }

    @Test
    void theEnvironmentComesFromTheCaller() {
        Manifest merged = LiveMountAuthority.manifestWithTrustedRuntimePolicies(
            sessionManifest(), trustedManifest());

        assertTrue(merged.environment().containsKey("API_KEY"),
            "runtime policies come from the trusted manifest");
        assertFalse(merged.environment().containsKey("PROVIDER_ONLY"),
            "an environment the caller never asked for is not part of the run's policy");
    }

    @Test
    void theAllowlistAndExposurePolicyComeFromTheCaller() {
        Manifest merged = LiveMountAuthority.manifestWithTrustedRuntimePolicies(
            sessionManifest(), trustedManifest());

        assertEquals(List.of("git", "tar"), merged.remoteMountCommandAllowlist());
        assertEquals(Set.of("/workspace/data"),
            merged.inContainerMountCredentialExposurePolicy().get("mount_scoped"));
    }

    @Test
    void aTrustedManifestWithoutAnExposurePolicyLeavesTheResultWithoutOne() {
        Manifest merged = LiveMountAuthority.manifestWithTrustedRuntimePolicies(
            sessionManifest(), Manifest.builder().root("/workspace").build());

        assertTrue(merged.inContainerMountCredentialExposurePolicy().isEmpty());
    }
}
