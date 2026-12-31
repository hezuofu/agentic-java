package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors the resume-then-create tail of {@code ensureSession} in {@code runtime/manager.ts}. */
class SandboxRuntimeEnsureSessionTest {

    private static class FakeSession implements SandboxSession {
        final String name;
        int closeCount;

        FakeSession(String name) {
            this.name = name;
        }

        @Override
        public String backendId() {
            return "stub";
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
        public void writeFile(String path, byte[] content) {}

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            return List.of();
        }

        @Override
        public boolean exists(String path) {
            return true;
        }

        @Override
        public byte[] createSnapshot() {
            return new byte[0];
        }

        @Override
        public void restoreSnapshot(byte[] data) {}

        @Override
        public void close() {
            closeCount++;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** A resumed session that records the reason it was booted with. */
    private static final class StartableResumedSession extends FakeSession
            implements io.agenticbox.sandbox.session.StartableSandboxSession {
        final List<String> starts = new ArrayList<>();
        private boolean running;

        StartableResumedSession(String name) {
            super(name);
        }

        @Override
        public void start(String reason) {
            starts.add(reason);
            running = true;
        }

        @Override
        public Boolean running() {
            return running;
        }
    }

    private static final class ResumingClient implements SandboxClient, SandboxResumeClient {
        final List<SandboxSession> resumable = new ArrayList<>();
        final List<SandboxSession> creatable = new ArrayList<>();
        int resumeCalls;
        int createCalls;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            createCalls++;
            return creatable.remove(0);
        }

        @Override
        public SandboxSession resume(ResumeArgs args) {
            resumeCalls++;
            return resumable.remove(0);
        }
    }

    private static SandboxSessionStateEnvelope envelope(Manifest manifest) {
        Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
        return SandboxSessionStateEnvelope.of("stub", record, Map.of());
    }

    private static SerializedSandboxState stateFor(
        Manifest manifest, SerializedSessionEntry entry
    ) {
        SandboxSessionStateEnvelope envelope = envelope(manifest);
        return new SerializedSandboxState(
            "stub", "writer", "writer", envelope, Map.of("writer", entry));
    }

    private static SerializedSessionEntry entry(
        Manifest manifest, Map<String, Object> providerState, boolean requiresFreshCreation
    ) {
        SandboxSessionStateEnvelope envelope = SandboxSessionStateEnvelope.of(
            "stub", ManifestRecords.serialize(manifest).record(), providerState);
        return new SerializedSessionEntry(
            "stub", "writer", "writer", envelope, false, false, requiresFreshCreation);
    }

    @Test
    void aLiveSessionWinsOverBothResumeAndCreate() {
        ResumingClient client = new ResumingClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        FakeSession live = new FakeSession("live");
        manager.adoptSession("writer", "writer", live, true);
        Manifest manifest = Manifest.builder().root("/workspace").build();

        SandboxRuntimeManager.SessionEnsured ensured = manager.ensureResumedSession(
            this, "writer", "writer", manifest, stateFor(manifest, entry(manifest, Map.of(), false)));

        assertSame(live, ensured.session());
        assertEquals(0, client.resumeCalls, "a live session is the same container; reviving would leak it");
        assertEquals(0, client.createCalls);
    }

    @Test
    void aPersistedEntryIsResumed() {
        ResumingClient client = new ResumingClient();
        FakeSession resumed = new FakeSession("resumed");
        client.resumable.add(resumed);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace").build();

        SandboxRuntimeManager.SessionEnsured ensured = manager.ensureResumedSession(
            this, "writer", "writer", manifest, stateFor(manifest, entry(manifest, Map.of(), false)));

        assertSame(resumed, ensured.session());
        assertEquals(1, client.resumeCalls);
        assertEquals(0, client.createCalls, "no second sandbox for work a resume could recover");
        assertTrue(manager.ownsSession("writer"));
    }

    @Test
    void aResumedStartableSessionIsBootedWithTheResumeReason() {
        ResumingClient client = new ResumingClient();
        StartableResumedSession resumed = new StartableResumedSession("resumed");
        client.resumable.add(resumed);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace").build();

        manager.ensureResumedSession(
            this, "writer", "writer", manifest, stateFor(manifest, entry(manifest, Map.of(), false)));

        assertEquals(List.of("resume"), resumed.starts,
            "the reference boots a resumed session with reason resume");
    }

    @Test
    void anEntryWithNonResumableMountAuthorityFallsBackToCreate() {
        ResumingClient client = new ResumingClient();
        FakeSession created = new FakeSession("created");
        client.creatable.add(created);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace").build();
        Map<String, Object> providerState = Map.of(
            MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true);

        SandboxRuntimeManager.SessionEnsured ensured = manager.ensureResumedSession(
            this, "writer", "writer", manifest,
            stateFor(manifest, entry(manifest, providerState, false)));

        assertSame(created, ensured.session());
        assertEquals(1, client.createCalls);
        assertEquals(0, client.resumeCalls, "an entry nothing can restore is dropped, not retried");
        assertTrue(ensured.state() == null || ensured.state().sessionsByAgent().isEmpty(),
            "the entry that was proven unusable must not be written back");
    }

    @Test
    void anEntryFlaggedForFreshCreationIsRefusedInsteadOfQuietlyRecreated() {
        ResumingClient client = new ResumingClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace").build();

        UserError refused = assertThrows(UserError.class, () -> manager.ensureResumedSession(
            this, "writer", "writer", manifest, stateFor(manifest, entry(manifest, Map.of(), true))));

        assertTrue(refused.getMessage().contains("cannot safely replace an owned sandbox"), refused.getMessage());
        assertEquals(0, client.createCalls,
            "the caller must decide to start fresh; silently creating would orphan the old sandbox");
    }
}
