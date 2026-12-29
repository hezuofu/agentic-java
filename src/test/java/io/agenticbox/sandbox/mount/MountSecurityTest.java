package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MountSecurityTest {

    @Test
    void rejectsUnacknowledgedInContainerCredentialMount() {
        S3MountEntry mount = new S3MountEntry(
                EntryCommon.empty(), "bucket", "/data", false,
                new MountStrategy("in_container", Map.of()),
                "my-bucket", null, null, null, null,
                "AKIA", "secret", null);
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("data", mount).build();

        assertThrows(SandboxMountError.class,
                () -> MountSecurity.validateMountCredentialBoundaries(manifest));
    }

    @Test
    void acceptsAcknowledgedMountScopedCredentialMount() {
        S3MountEntry mount = new S3MountEntry(
                EntryCommon.empty(), "bucket", "/data", false,
                new MountStrategy("in_container", Map.of()),
                "my-bucket", null, null, null, null,
                "AKIA", "secret", null);
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("data", mount).build()
                .withInContainerMountCredentialExposureAcknowledged("/data");

        assertDoesNotThrow(() -> MountSecurity.validateMountCredentialBoundaries(manifest));
    }

    @Test
    void outsideSandboxStrategyNeedsNoAcknowledgement() {
        S3MountEntry mount = new S3MountEntry(
                EntryCommon.empty(), "bucket", "/data", false,
                new MountStrategy("local_bind", Map.of()),
                "my-bucket", null, null, null, null,
                "AKIA", "secret", null);
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("data", mount).build();

        assertDoesNotThrow(() -> MountSecurity.validateMountCredentialBoundaries(manifest));
    }

    @Test
    void credentiallessInContainerMountIsAllowed() {
        S3MountEntry mount = new S3MountEntry(
                EntryCommon.empty(), "bucket", "/data", false,
                new MountStrategy("in_container", Map.of()),
                "my-bucket", null, null, null, null,
                null, null, null);
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("data", mount).build();

        assertDoesNotThrow(() -> MountSecurity.validateMountCredentialBoundaries(manifest));
    }

    @Test
    void detectsCredentialFileEnvironmentNames() {
        assertTrueName("GOOGLE_APPLICATION_CREDENTIALS");
        assertTrueName("AWS_SHARED_CREDENTIALS_FILE");
        assertTrueName("RCLONE_CONFIG_MAIN_FILE");
    }

    private static void assertTrueName(String name) {
        org.junit.jupiter.api.Assertions.assertTrue(MountSecurity.isMountCredentialFileEnvironmentName(name));
    }
}
