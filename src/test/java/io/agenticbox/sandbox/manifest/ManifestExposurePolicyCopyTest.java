package io.agenticbox.sandbox.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors copyManifestMountCredentialExposurePolicy(target, ...sources). */
class ManifestExposurePolicyCopyTest {

    private static Manifest empty() {
        return Manifest.builder().root("/workspace").build();
    }

    @Test
    void unionsPoliciesOfAllSources() {
        Manifest first = empty()
            .withInContainerMountCredentialExposureAcknowledged("/workspace/a");
        Manifest second = empty()
            .withInContainerMountCredentialExposureAcknowledged("/workspace/b")
            .withInContainerMountBroadCredentialExposureAcknowledged("/workspace/c");

        Manifest target = empty().copyInContainerMountCredentialExposurePolicy(List.of(first, second));

        assertTrue(target.acknowledgesInContainerMountCredentialExposure(
            "/workspace/a", "mount_scoped"));
        assertTrue(target.acknowledgesInContainerMountCredentialExposure(
            "/workspace/b", "mount_scoped"));
        assertFalse(target.acknowledgesInContainerMountCredentialExposure(
            "/workspace/c", "mount_scoped"));
        assertTrue(target.acknowledgesInContainerMountCredentialExposure(
            "/workspace/c", "broad"));
    }

    @Test
    void sourcePolicyReplacesTheTargetsOwnPolicy() {
        Manifest source = empty()
            .withInContainerMountCredentialExposureAcknowledged("/workspace/source");
        Manifest target = empty()
            .withInContainerMountCredentialExposureAcknowledged("/workspace/target")
            .copyInContainerMountCredentialExposurePolicy(List.of(source));

        assertTrue(target.acknowledgesInContainerMountCredentialExposure(
            "/workspace/source", "mount_scoped"));
        assertFalse(target.acknowledgesInContainerMountCredentialExposure(
            "/workspace/target", "mount_scoped"));
    }

    @Test
    void emptyUnionLeavesTheTargetUntouched() {
        Manifest target = empty()
            .withInContainerMountCredentialExposureAcknowledged("/workspace/keep")
            .copyInContainerMountCredentialExposurePolicy(List.of(empty()));

        assertTrue(target.acknowledgesInContainerMountCredentialExposure(
            "/workspace/keep", "mount_scoped"));
        assertEquals(1, target.inContainerMountCredentialExposurePolicy().size());    }
}
