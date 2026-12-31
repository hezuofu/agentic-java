package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Resume through the envelope record: the persisted manifest is rebound before the client sees it. */
class ResumeManifestRebindTest {

    private static S3MountEntry s3(String accessKey, String secret) {
        return s3(accessKey, secret, "modal_cloud_bucket");
    }

    /**
     * In-container mounts are refused at resume (their helper ran inside the old sandbox), so the
     * rebind tests use a provider-native strategy that still carries credentials.
     */
    private static S3MountEntry s3(String accessKey, String secret, String strategy) {
        return new S3MountEntry(EntryCommon.empty(), "s3://bucket", "/mnt/bucket", false,
            new MountStrategy(strategy, Map.of()), "bucket", null, null, null, null,
            accessKey, secret, null);
    }

    private static Manifest manifest(S3MountEntry mount) {
        return Manifest.builder().root("/workspace").putEntry("bucket", mount).build();
    }

    private static final class RecordingResumeClient implements SandboxClient, SandboxResumeClient {
        SandboxResumeClient.ResumeArgs lastArgs;

        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            return new NoopSession();
        }

        @Override
        public SandboxSession resume(ResumeArgs args) {
            lastArgs = args;
            return new NoopSession();
        }
    }

    @Test
    void resumedSessionReceivesReboundCredentials() {
        Manifest persisted = ManifestRecords.deserialize(new LinkedHashMap<>(
            ManifestRecords.serialize(manifest(s3("AKIA", "secret"))).record()));
        SandboxSessionStateEnvelope state = new SandboxSessionStateEnvelope(
            6, "fake", false, persisted.entries().isEmpty() ? Map.of() : recordOf(manifest(s3("AKIA", "secret"))),
            null, null, null, true, Map.of(), Map.of());
        RecordingResumeClient client = new RecordingResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        manager.resumeSession("agent", "agent", state, manifest(s3("AKIA", "secret")));

        assertNotNull(client.lastArgs);
        S3MountEntry rebound = (S3MountEntry) client.lastArgs.manifest().entries().get("bucket");
        assertEquals("AKIA", rebound.accessKeyId());
        assertEquals("secret", rebound.secretAccessKey());
    }

    @Test
    void aStrippedPersistedManifestCannotBeResumedWithoutTrustedCredentials() {
        Map<String, Object> strippedRecord = recordOf(manifest(s3("AKIA", "secret")));
        SandboxSessionStateEnvelope state = new SandboxSessionStateEnvelope(
            6, "fake", false, strippedRecord, null, null, null, true, Map.of(),
            Map.of(io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS,
                List.of("bucket")));
        RecordingResumeClient client = new RecordingResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        // The stripped record no longer carries credentials, so rebinding has nothing to restore.
        assertThrows(io.agenticbox.sandbox.error.SandboxMountError.class,
            () -> manager.resumeSession("agent", "agent", state, manifest(s3(null, null))));
        assertNull(client.lastArgs);
    }

    @Test
    void persistedInContainerMountsCannotBeResumed() {
        Map<String, Object> record = recordOf(manifest(s3("AKIA", "secret", "in_container")));
        SandboxSessionStateEnvelope state = new SandboxSessionStateEnvelope(
            6, "fake", false, record, null, null, null, true, Map.of(),
            Map.of(io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS,
                List.of("bucket")));
        RecordingResumeClient client = new RecordingResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        assertThrows(io.agenticbox.sandbox.error.SandboxMountError.class,
            () -> manager.resumeSession("agent", "agent", state,
                manifest(s3("AKIA", "secret", "in_container"))));
        assertNull(client.lastArgs, "a refused resume never reaches the client");
    }

    @Test
    void emptyEnvelopeManifestIsAllowed() {
        RecordingResumeClient client = new RecordingResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        SandboxSessionStateEnvelope state = SandboxSessionStateEnvelope.of("fake", Map.of(), Map.of());

        manager.resumeSession("agent", "agent", state, manifest(s3("AKIA", "secret")));

        assertNotNull(client.lastArgs);
        assertNotNull(client.lastArgs.manifest().entries().get("bucket"));
    }

    @Test
    void nonResumableMarkerStillRefuses() {
        RecordingResumeClient client = new RecordingResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        SandboxSessionStateEnvelope state = new SandboxSessionStateEnvelope(
            6, "fake", false, Map.of(), null, null, null, true, Map.of(),
            Map.of(io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY,
                true));

        assertThrows(UserError.class,
            () -> manager.resumeSession("agent", "agent", state, manifest(s3("AKIA", "secret"))));
    }

    private static Map<String, Object> recordOf(Manifest manifest) {
        return new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
    }

    private static final class NoopSession implements SandboxSession {
        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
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
            return true;
        }

        @Override
        public byte[] createSnapshot() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }
}
