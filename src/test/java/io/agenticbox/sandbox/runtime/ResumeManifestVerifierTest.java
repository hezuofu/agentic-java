package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxMountError;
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
        assertSame(trusted, ResumeManifestVerifier.resolveTrustedManifestForResume((Manifest) null, trusted));
    }

    @Test
    void missingTrustedManifestIsRejected() {
        assertThrows(
            UserError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(Manifest.create(), (Manifest) null)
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

    @Test
    void theClientHookResolvesTheTrustedManifestBeforeResuming() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        Manifest rewritten = manifestWithMount("/workspace", "data", "/data", "local_bind");
        SandboxClient client = hookClient(candidate -> rewritten);

        assertSame(rewritten,
            ResumeManifestVerifier.resolveTrustedManifestForResume(client, trusted),
            "the provider's rewrite is what later guards and the client see");
    }

    @Test
    void aHookThatReturnsNothingFallsBackToTheCallersManifest() {
        Manifest trusted = manifestWithMount("/workspace", "data", "/data", "local_bind");
        SandboxClient client = hookClient(candidate -> null);

        assertSame(trusted, ResumeManifestVerifier.resolveTrustedManifestForResume(client, trusted));
    }

    @Test
    void noTrustedManifestStaysNullThroughTheHook() {
        SandboxClient client = hookClient(candidate -> candidate);

        assertNull(ResumeManifestVerifier.resolveTrustedManifestForResume(client, null));
    }

    @Test
    void aRewriteThatExposesMountCredentialsInContainerIsRefused() {
        // The provider hook is not a way to launder authority: whatever it returns still has to pass the
        // same credential-boundary check the reference applies to a resolved trusted manifest.
        Manifest withoutMount = Manifest.builder().root("/workspace").build();
        Manifest exposed = manifestWithMount("/workspace", "data", "/data", "in_container");
        SandboxClient client = hookClient(candidate -> exposed);

        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> ResumeManifestVerifier.resolveTrustedManifestForResume(client, withoutMount));
        assertEquals(SandboxErrorCode.MOUNT_ERROR, error.code());
    }

    private static SandboxClient hookClient(java.util.function.UnaryOperator<Manifest> hook) {
        return new SandboxClient() {
            @Override
            public String backendId() {
                return "stub";
            }

            @Override
            public Manifest resolveTrustedManifestForResume(Manifest manifest) {
                return hook.apply(manifest);
            }

            @Override
            public io.agenticbox.sandbox.session.SandboxSession create(
                io.agenticbox.sandbox.client.SandboxClientCreateArgs args) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
