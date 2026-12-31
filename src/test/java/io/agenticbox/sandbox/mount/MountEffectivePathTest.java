package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports {@code validateMountCredentialBoundariesAtEffectivePath} and {@code resolveAndValidateMountEnvironment}. */
class MountEffectivePathTest {

    private static S3MountEntry s3InContainer(String mountPath, String accessKeyId, String secretAccessKey) {
        return new S3MountEntry(
                EntryCommon.empty(),
                "s3://bucket/prefix",
                mountPath,
                false,
                new MountStrategy("in_container", Map.of()),
                "bucket",
                "prefix",
                "us-east-1",
                null,
                null,
                accessKeyId,
                secretAccessKey,
                null);
    }

    private static Manifest manifestWith(io.agenticbox.sandbox.entries.Entry entry) {
        return Manifest.builder().putEntry("data", entry).build();
    }

    @Test
    void acknowledgedDeclaredPathButDifferentEffectivePathIsRejected() {
        Manifest manifest = manifestWith(s3InContainer("/workspace/data", "AKIA", "SECRET"))
                .withInContainerMountCredentialExposureAcknowledged("/workspace/data");
        SandboxMountError error = assertThrows(SandboxMountError.class, () ->
                MountSecurity.validateMountCredentialBoundariesAtEffectivePath(
                        manifest, "data", manifest.mountTargets().get(0).entry(), "/workspace/other"));
        assertEquals(SandboxErrorCode.MOUNT_CONFIG_INVALID, error.code());
        assertEquals("mount_scoped", error.details().get("credentialAuthority"));
        assertEquals("s3_mount", error.details().get("mountType"));
    }

    @Test
    void matchingEffectivePathIsAcceptedAndRecorded() {
        Manifest manifest = manifestWith(s3InContainer("/workspace/data", "AKIA", "SECRET"));
        manifest.withInContainerMountCredentialExposureAcknowledged("/workspace/data");
        MountSecurity.MountCredentialExposureDecision decision =
                MountSecurity.validateMountCredentialBoundariesAtEffectivePath(
                        manifest, "data", manifest.mountTargets().get(0).entry(), "/workspace//data/");
        assertTrue(decision.credentialExposureAcknowledged());
        assertEquals("/workspace/data", MountSecurity.validatedMountEffectivePath(manifest, "data"));
    }

    @Test
    void unacknowledgedMountReportsNoExposure() {
        Manifest manifest = manifestWith(s3InContainer("/workspace/data", "AKIA", "SECRET"));
        MountSecurity.MountCredentialExposureDecision decision =
                MountSecurity.validateMountCredentialBoundariesAtEffectivePath(
                        manifest, "data", manifest.mountTargets().get(0).entry(), "/workspace/data");
        assertFalse(decision.credentialExposureAcknowledged());
        assertFalse(decision.broadCredentialExposureAcknowledged());
        assertEquals("/workspace/data", MountSecurity.validatedMountEffectivePath(manifest, "data"));
    }

    @Test
    void acknowledgedPathWithMatchingEffectivePathReportsMountScopedExposure() {
        Manifest base = manifestWith(s3InContainer("/workspace/data", "AKIA", "SECRET"));
        Manifest manifest = base.toBuilder()
                .mountCredentialExposurePolicy(
                        Map.of("mount_scoped", java.util.Set.of("absolute:/workspace/data")))
                .build();
        assertTrue(manifest.acknowledgesInContainerMountCredentialExposure("/workspace/data", "mount_scoped"));
        MountSecurity.MountCredentialExposureDecision decision =
                MountSecurity.validateMountCredentialBoundariesAtEffectivePath(
                        manifest, "data", manifest.mountTargets().get(0).entry(), "/workspace/data");
        assertTrue(decision.credentialExposureAcknowledged());
        assertFalse(decision.broadCredentialExposureAcknowledged());
    }

    @Test
    void genericMountHasNoSdkOwnedCapability() {
        MountEntry mount = new MountEntry(
                EntryCommon.empty(),
                "s3://bucket/prefix",
                "/workspace/data",
                false,
                new MountStrategy("in_container", Map.of()),
                "s3",
                Map.of("bucket", "bucket"),
                Map.of("accessKeyId", "AKIA", "secretAccessKey", "SECRET"));
        Manifest manifest = manifestWith(mount).toBuilder()
                .mountCredentialExposurePolicy(
                        Map.of("mount_scoped", java.util.Set.of("absolute:/workspace/data")))
                .build();
        SandboxMountError error = assertThrows(SandboxMountError.class, () ->
                MountSecurity.validateMountCredentialBoundariesAtEffectivePath(
                        manifest, "data", mount, "/workspace/data"));
        assertTrue(error.getMessage().startsWith("Credential-bearing in-container mounts"));
    }

    @Test
    void environmentResolutionWithoutEnvironmentCredentialMountsReturnsACopy() {
        Manifest manifest = manifestWith(s3InContainer("/workspace/data", "AKIA", "SECRET"));
        Manifest resolved = MountSecurity.resolveAndValidateMountEnvironment(manifest);
        assertNotNull(resolved);
        assertFalse(resolved == manifest);
    }

    @Test
    void resolvedEnvironmentCarriesValuesAndKeepsEphemeralFlags() {
        MountEntry mount = new MountEntry(
                EntryCommon.empty(),
                "s3://bucket/prefix",
                "/workspace/data",
                false,
                new MountStrategy("e2b_cloud_bucket", Map.of()),
                "s3",
                Map.of("bucket", "bucket"),
                Map.of());
        Manifest manifest = Manifest.builder()
                .putEntry("data", mount)
                .putEnvironment("SECRET_TOKEN", Environment.ephemeral("resolved-value"))
                .build();
        Manifest resolved = MountSecurity.resolveAndValidateMountEnvironment(manifest);
        assertEquals("resolved-value", resolved.environment().get("SECRET_TOKEN").value());
        assertTrue(resolved.environment().get("SECRET_TOKEN").ephemeral());
        assertFalse(resolved.environment().get("SECRET_TOKEN").hasResolver());
    }
}
