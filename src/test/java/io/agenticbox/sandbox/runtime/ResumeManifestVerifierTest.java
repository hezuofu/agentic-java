package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Resume must not widen mount or credential scope. */
class ResumeManifestVerifierTest {

    private static Manifest manifestWithMount(String root, String logicalPath, String mountPath,
                                              String strategyType) {
        Manifest.Builder builder = Manifest.builder().root(root);
        if (logicalPath != null) {
            builder.putEntry(logicalPath, mount(mountPath, strategyType));
        }
        return builder.build();
    }

    private static MountEntry mount(String mountPath, String strategyType) {
        return new MountEntry(EntryCommon.empty(), "/host/path", mountPath, Boolean.TRUE,
                new MountStrategy(strategyType, Map.of()), "local", Map.of(), Map.of());
    }

    @Test
    void identicalManifestsResolveToTrusted() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest requested = manifestWithMount("/workspace", "data", "/data", "local_bind");

        assertSame(trusted, ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted));
    }

    @Test
    void nullRequestedManifestUsesTrusted() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        assertSame(trusted, ResumeManifestVerifier.resolveTrustedManifestForResume(null, trusted));
    }

    @Test
    void missingTrustedManifestIsRejected() {
        assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(Manifest.create(), null)
        );
    }

    @Test
    void rootChangeIsRejected() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest requested = manifestWithMount("/other", "data", "/data", "local_bind");

        UserError error = assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted)
        );
        assertTrue(error.getMessage().contains("root changed"));
    }

    @Test
    void addedMountIsRejected() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest.Builder builder = Manifest.builder().root("/workspace");
        builder.putEntry("data", mount("/data", "local_bind"));
        builder.putEntry("secret", mount("/etc/secret", "local_bind"));

        UserError error = assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(builder.build(), trusted)
        );
        assertTrue(error.getMessage().contains("added mount"));
    }

    @Test
    void droppedMountIsRejected() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest requested = Manifest.builder().root("/workspace").build();

        UserError error = assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted)
        );
        assertTrue(error.getMessage().contains("dropped mount"));
    }

    @Test
    void mountPathChangeIsRejected() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest requested = manifestWithMount("/workspace", "data", "/etc/data", "local_bind");

        UserError error = assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted)
        );
        assertTrue(error.getMessage().contains("changed mount"));
    }

    @Test
    void strategyChangeIsRejected() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest requested = manifestWithMount("/workspace", "data", "/data", "docker_volume");

        UserError error = assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted)
        );
        assertTrue(error.getMessage().contains("changed mount"));
    }

    @Test
    void addedCredentialEnvironmentIsRejected() {
        Manifest trusted = Manifest.builder().root("/workspace").build();
        Manifest requested = Manifest.builder().root("/workspace")
                .putEnvironment("GOOGLE_APPLICATION_CREDENTIALS", "/workspace/key.json")
                .build();

        UserError error = assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted)
        );
        assertTrue(error.getMessage().contains("credential environment"));
    }

    @Test
    void ordinaryEnvironmentChangesAreAllowed() {
        Manifest trusted = Manifest.builder().root("/workspace")
                .putEnvironment("LANG", "C")
                .build();
        Manifest requested = Manifest.builder().root("/workspace")
                .putEnvironment("LANG", "C")
                .putEnvironment("DEBUG", "1")
                .build();

        assertSame(trusted, ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted));
    }

    @Test
    void trailingSlashRootIsNormalized() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest requested = manifestWithMount("/workspace/", "data", "/data/", "local_bind");

        assertEquals(
            ResumeManifestVerifier.mountTopology(trusted),
            ResumeManifestVerifier.mountTopology(requested)
        );
        assertSame(trusted, ResumeManifestVerifier.resolveTrustedManifestForResume(requested, trusted));
    }
}
