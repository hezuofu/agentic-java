package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Caller-supplied session state is rebuilt from the trusted manifest before anything resumes. */
class SandboxExplicitSessionStateTest {

    private static S3MountEntry s3(String accessKey, String secret, String strategy) {
        return new S3MountEntry(EntryCommon.empty(), "s3://bucket", "/mnt/bucket", false,
            new MountStrategy(strategy, Map.of()), "bucket", null, null, null, null,
            accessKey, secret, null);
    }

    private static Manifest manifest(String environment, S3MountEntry mount) {
        Manifest.Builder builder = Manifest.builder().root("/workspace");
        if (environment != null) {
            builder.putEnvironment("TOKEN", environment);
        }
        if (mount != null) {
            builder.putEntry("bucket", mount);
        }
        return builder.build();
    }

    private static Map<String, Object> recordOf(Manifest manifest) {
        return new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
    }

    private static SandboxSessionStateEnvelope envelope(String backendId, Manifest manifest) {
        return SandboxSessionStateEnvelope.of(backendId, recordOf(manifest), Map.of());
    }

    /** Client that can resume, with a controllable backend and environment-preparation mode. */
    private static class ResumeClient implements SandboxClient, SandboxResumeClient {
        private final String backendId;
        private final String environmentPreparation;
        private final SandboxSession session;
        ResumeArgs lastArgs;
        RuntimeException resumeFailure;
        java.util.function.UnaryOperator<Manifest> trustedManifestHook;

        ResumeClient() {
            this("stub", null);
        }

        ResumeClient(SandboxSession session) {
            this("stub", null, session);
        }

        ResumeClient(String backendId, String environmentPreparation) {
            this(backendId, environmentPreparation, null);
        }

        ResumeClient(String backendId, String environmentPreparation, SandboxSession session) {
            this.backendId = backendId;
            this.environmentPreparation = environmentPreparation;
            this.session = session;
        }

        @Override
        public String backendId() {
            return backendId;
        }

        @Override
        public String environmentPreparation() {
            return environmentPreparation;
        }

        @Override
        public boolean canSerializeSessionState() {
            return true;
        }

        @Override
        public Manifest resolveTrustedManifestForResume(Manifest manifest) {
            return trustedManifestHook == null ? manifest : trustedManifestHook.apply(manifest);
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxSession resume(ResumeArgs args) {
            lastArgs = args;
            if (resumeFailure != null) {
                throw resumeFailure;
            }
            return session;
        }
    }

    /** Session that only needs to exist so the manager has something to register. */
    private static final class RecordingSession implements SandboxSession {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxExecResult execCommand(io.agenticbox.sandbox.session.ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            return new byte[0];
        }

        @Override
        public void restoreSnapshot(byte[] data) {}

        @Override
        public void close() {}
    }

    /** Client without the resume capability. */
    private static final class NoResumeClient implements SandboxClient {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void aClientWithoutResumeIsRefusedWithTheReferenceMessage() {
        UserError error = assertThrows(
            UserError.class,
            () -> SandboxExplicitSessionState.prepare(
                new NoResumeClient(), envelope("stub", manifest(null, null)), manifest(null, null), false));

        assertEquals("Sandbox client must implement resume() to restore sandbox session state.",
            error.getMessage());
    }

    @Test
    void inContainerMountsInEitherManifestAreRefused() {
        S3MountEntry inContainer = s3("AKIA", "secret", "in_container");

        UserError fromTrusted = assertThrows(
            UserError.class,
            () -> SandboxExplicitSessionState.prepare(
                new ResumeClient(), envelope("stub", manifest(null, null)),
                manifest(null, inContainer), false));
        assertTrue(fromTrusted.getMessage().contains("in-container mounts cannot be resumed safely"));

        UserError fromPersisted = assertThrows(
            UserError.class,
            () -> SandboxExplicitSessionState.prepare(
                new ResumeClient(), envelope("stub", manifest(null, inContainer)),
                manifest(null, null), false));
        assertTrue(fromPersisted.getMessage().contains("in-container mounts cannot be resumed safely"));
    }

    @Test
    void dockerStateThatDropsAnEnvironmentVariableIsRefused() {
        UserError error = assertThrows(
            UserError.class,
            () -> SandboxExplicitSessionState.prepare(
                new ResumeClient("docker", null),
                envelope("docker", manifest("old", null)),
                manifest(null, null),
                false));

        assertTrue(error.getMessage().contains("removes an environment variable"));
    }

    @Test
    void dockerStateKeepsWorkingWhenTheVariableSurvives() {
        SandboxExplicitSessionState.Prepared prepared = SandboxExplicitSessionState.prepare(
            new ResumeClient("docker", null),
            envelope("docker", manifest("kept", null)),
            manifest("kept", null),
            false);

        assertEquals("kept", prepared.environment().get("TOKEN"));
    }

    @Test
    void hostedPreparationMaterializesTheTrustedEnvironment() {
        // Explicit caller state keeps its credentials; only the environment is stale.
        Manifest persisted = manifest("stale", s3("AKIA", "secret", "modal_cloud_bucket"));
        Manifest trusted = manifest("fresh", s3("AKIA", "secret", "modal_cloud_bucket"));

        SandboxExplicitSessionState.Prepared prepared = SandboxExplicitSessionState.prepare(
            new ResumeClient(), envelope("stub", persisted), trusted, false);

        assertEquals(Map.of("TOKEN", "fresh"), prepared.environment(),
            "stale environment values never survive a resume");
        S3MountEntry rebound = (S3MountEntry) prepared.resumeManifest().entries().get("bucket");
        assertEquals("AKIA", rebound.accessKeyId());
        assertEquals("secret", rebound.secretAccessKey());
        assertEquals("/workspace", prepared.trustedManifest().root(),
            "the trusted manifest comes back as resolved trusted configuration");
        assertEquals(trusted.environment().keySet(), prepared.trustedManifest().environment().keySet());
    }

    @Test
    void clientPreparedStateKeepsItsTopologyButTakesTrustedAuthority() {
        Manifest persisted = manifest("stale", s3("AKIA", "secret", "modal_cloud_bucket"));
        Manifest trusted = manifest("fresh", s3("AKIA", "secret", "modal_cloud_bucket"));

        SandboxExplicitSessionState.Prepared prepared = SandboxExplicitSessionState.prepare(
            new ResumeClient("stub", "client"), envelope("stub", persisted), trusted, false);

        assertEquals(Map.of("TOKEN", "fresh"), prepared.environment());
        S3MountEntry rebound = (S3MountEntry) prepared.resumeManifest().entries().get("bucket");
        assertEquals("AKIA", rebound.accessKeyId(),
            "credentials still come from the trusted manifest, not the caller's copy");
    }

    @Test
    void aProviderRewriteDecidesHowClientPreparedPolicySeesTheManifest() {
        // A provider can resolve host paths into in-container mounts, which makes a previously resumable
        // state unsafe. The policy check therefore has to run on the provider's manifest, not the
        // caller's — the reference resolves first on exactly this branch.
        ResumeClient client = new ResumeClient("stub", "client");
        // Credential-free, so the credential-boundary check passes and the in-container policy is what
        // decides; the point is which manifest that policy looked at.
        client.trustedManifestHook = manifest -> Manifest.builder().root("/workspace")
            .putEnvironment("TOKEN", "fresh")
            .putEntry("bucket", new io.agenticbox.sandbox.entries.MountEntry(
                io.agenticbox.sandbox.entries.EntryCommon.empty(), null, "/mnt/bucket",
                Boolean.TRUE, new io.agenticbox.sandbox.entries.MountStrategy("in_container", Map.of()),
                "local", Map.of(), Map.of()))
            .build();
        Manifest trusted = manifest("fresh", null);

        UserError error = assertThrows(UserError.class,
            () -> SandboxExplicitSessionState.prepare(client, envelope("stub", trusted), trusted, false));

        assertTrue(error.getMessage().contains("in-container mounts cannot be resumed safely"),
            error.getMessage());
    }

    @Test
    void aProviderRewriteIsWhatAHostedResumeCarries() {
        ResumeClient client = new ResumeClient();
        client.trustedManifestHook = manifest -> Manifest.builder()
            .root(manifest.root())
            .putEnvironment("TOKEN", "provider")
            .putEnvironment("PROVIDER_ADDED", "yes")
            .build();
        Manifest trusted = manifest("fresh", null);

        SandboxExplicitSessionState.Prepared prepared = SandboxExplicitSessionState.prepare(
            client, envelope("stub", trusted), trusted, false);

        assertEquals("yes", prepared.resumeManifest().resolveEnvironment(Map.of()).get("PROVIDER_ADDED"),
            "the provider's rewrite reaches the resumed manifest");
        assertEquals("provider", prepared.trustedManifest().resolveEnvironment(Map.of()).get("TOKEN"),
            "the rewritten value is also what this runtime records as trusted");
    }

    @Test
    void anAlreadyResolvedManifestIsNotHandedToTheProviderTwice() {
        ResumeClient client = new ResumeClient();
        int[] calls = {0};
        client.trustedManifestHook = manifest -> {
            calls[0]++;
            return manifest;
        };
        Manifest trusted = manifest("fresh", null);

        SandboxExplicitSessionState.prepare(client, envelope("stub", trusted), trusted, true);

        assertEquals(0, calls[0],
            "trustedManifestAlreadyResolved means the caller already ran the hook; running it again "
                + "could apply a non-idempotent rewrite twice");
    }

    @Test
    void clientPreparedResumeHandsTheClientTheTrustedManifestNotTheCallersTopology() {
        // A caller can ship a state whose own manifest disagrees with trusted configuration in ways
        // this runtime cannot vouch for. For a client-prepared backend the reference resumes with the
        // caller's state untouched and supplies the trusted manifest as the authority source, so the
        // rebound copy must never be what the client receives.
        Manifest persisted = manifest("stale", s3("AKIA", "secret", "modal_cloud_bucket"));
        Manifest trusted = manifest("fresh", s3("AKIA", "secret", "modal_cloud_bucket"));

        SandboxExplicitSessionState.Prepared prepared = SandboxExplicitSessionState.prepare(
            new ResumeClient("stub", "client"), envelope("stub", persisted), trusted, false);

        assertSame(prepared.trustedManifest(), prepared.resumeManifest(),
            "the client gets the trusted manifest itself, not a copy rebound from the caller's state");
        assertEquals("fresh", prepared.resumeManifest().resolveEnvironment(Map.of()).get("TOKEN"));
    }

    @Test
    void aMountAuthorityMismatchIsAMountErrorNotAUserError() {
        // A different mount path is a topology disagreement: the state cannot describe the trusted
        // authority, whatever its credentials say.
        Manifest persisted = manifest(null, s3("AKIA", "secret", "modal_cloud_bucket"));
        Manifest trusted = Manifest.builder()
            .root("/workspace")
            .putEntry("bucket", new S3MountEntry(EntryCommon.empty(), "s3://bucket", "/mnt/other", false,
                new MountStrategy("modal_cloud_bucket", Map.of()), "bucket", null, null, null, null,
                "AKIA", "secret", null))
            .build();

        SandboxMountError error = assertThrows(
            SandboxMountError.class,
            () -> SandboxExplicitSessionState.prepare(
                new ResumeClient(), envelope("stub", persisted), trusted, false));

        assertEquals(SandboxErrorCode.MOUNT_CONFIG_INVALID, error.code());
        // Either the rebind's own topology guard or the authority guard may fire first; both name the
        // disagreement rather than silently resuming with the wrong mount.
        assertTrue(error.getMessage().toLowerCase().contains("mount"), error.getMessage());
    }

    @Test
    void anEmptyPersistedManifestStillResolvesTheTrustedOne() {
        SandboxExplicitSessionState.Prepared prepared = SandboxExplicitSessionState.prepare(
            new ResumeClient(), envelope("stub", Manifest.builder().build()), manifest("fresh", null), false);

        assertEquals(Map.of("TOKEN", "fresh"), prepared.environment());
        assertTrue(prepared.resumeManifest().environment().containsKey("TOKEN"));
    }

    @Test
    void theManagerRegistersTheResumedSessionWithTheRebuiltManifest() {
        RecordingSession session = new RecordingSession();
        ResumeClient client = new ResumeClient(session);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest trusted = manifest("fresh", null);

        SandboxSession resumed = manager.resumeExplicitSessionState(
            "writer", "writer", envelope("stub", manifest("stale", null)), trusted);

        assertSame(session, resumed);
        assertNotNull(client.lastArgs);
        assertEquals("fresh", client.lastArgs.manifest().resolveEnvironment(Map.of()).get("TOKEN"),
            "the client resumes with the trusted environment, not the caller's stale copy");
        assertTrue(manager.ownsSession("writer"), "a resumed session must be closed by this runtime");
        assertEquals(Set.of("writer"), manager.agentKeys());
    }

    @Test
    void aFailedResumeLeavesNothingRegistered() {
        ResumeClient client = new ResumeClient(new RecordingSession());
        client.resumeFailure = new IllegalStateException("backend refused");
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        IllegalStateException error = assertThrows(
            IllegalStateException.class,
            () -> manager.resumeExplicitSessionState(
                "writer", "writer", envelope("stub", manifest("stale", null)), manifest("fresh", null)));

        assertEquals("backend refused", error.getMessage());
        assertTrue(manager.session("writer").isEmpty());
        assertFalse(manager.ownsSession("writer"));
    }

    @Test
    void aClientWithoutResumeFailsBeforeAnyStateIsTouched() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new NoResumeClient());

        assertThrows(
            UserError.class,
            () -> manager.resumeExplicitSessionState(
                "writer", "writer", envelope("stub", manifest(null, null)), manifest(null, null)));
        assertTrue(manager.session("writer").isEmpty());
    }

    @Test
    void aMissingTrustedManifestIsRefused() {
        UserError error = assertThrows(
            UserError.class,
            () -> SandboxExplicitSessionState.prepare(
                new ResumeClient(), envelope("stub", Manifest.builder().build()), null, true));

        assertTrue(error.getMessage().contains("requires a current trusted manifest"));
        assertEquals(List.of(), List.of());
    }
}
