package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Resume-time mount authority assertions, mirroring assertMountCredentialsRebound. */
class MountCredentialsReboundTest {

    private static S3MountEntry s3() {
        return new S3MountEntry(EntryCommon.empty(), "s3://bucket", "/data", false,
            new MountStrategy("in_container", Map.of()), "bucket", null, null, null, "aws",
            "key", "secret", null);
    }

    private static Manifest mountManifest() {
        return Manifest.builder().root("/workspace").entries(Map.<String, Entry>of("data", s3())).build();
    }

    @Test
    void nonResumableAuthorityIsRefusedFirst() {
        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> MountSecurity.assertMountCredentialsRebound(
                Map.of(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true),
                mountManifest()));

        assertTrue(error.getMessage().startsWith("Sandbox session state contains non-resumable mount authority"),
            error.getMessage());
        assertTrue("mount_config_invalid".equals(error.code().wireValue()));
    }

    @Test
    void redactedCredentialPathsAreListedInTheRefusal() {
        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> MountSecurity.assertMountCredentialsRebound(
                Map.of(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, List.of("data")),
                mountManifest()));

        assertTrue(error.getMessage().contains("requires trusted mount credentials for these entry paths: data"),
            error.getMessage());
    }

    @Test
    void inContainerMountsCannotBeResumed() {
        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> MountSecurity.assertMountCredentialsRebound(Map.of(), mountManifest()));

        assertTrue(error.getMessage().startsWith(
            "Sandbox session state with in-container mounts cannot be resumed safely"), error.getMessage());
    }

    @Test
    void persistedTopologyNeedsATrustedRebind() {
        io.agenticbox.sandbox.entries.MountEntry bind = new io.agenticbox.sandbox.entries.MountEntry(
            EntryCommon.empty(), "/host/data", "/data", Boolean.TRUE,
            new MountStrategy("local_bind", Map.of()), "local", Map.of(), Map.of());
        Manifest persisted = Manifest.builder().root("/workspace")
            .entries(Map.<String, Entry>of("data", bind))
            .build();
        LiveMountAuthority.recordPersistedMountTopology(persisted);

        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> MountSecurity.assertMountCredentialsRebound(Map.of(), persisted));

        assertTrue(error.getMessage().startsWith(
            "Persisted sandbox mount topology must be rebound"), error.getMessage());
    }

    @Test
    void aCleanManifestWithoutMountsPasses() {
        MountSecurity.assertMountCredentialsRebound(Map.of(),
            Manifest.builder().root("/workspace").build());
    }
}
