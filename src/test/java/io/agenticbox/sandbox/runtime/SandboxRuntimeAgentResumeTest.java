package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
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

/** Mirrors the persisted-entry half of {@code resumeSessionForAgent} in {@code runtime/manager.ts}. */
class SandboxRuntimeAgentResumeTest {

    private static final class FakeSession implements SandboxSession {
        int closeCount;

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
    }

    private static class ResumingClient implements SandboxClient, SandboxResumeClient {
        final List<SandboxSession> queued = new ArrayList<>();
        final List<Manifest> resumedWith = new ArrayList<>();
        RuntimeException resumeFailure;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxSession resume(ResumeArgs args) {
            if (resumeFailure != null) {
                throw resumeFailure;
            }
            resumedWith.add(args.manifest());
            return queued.remove(0);
        }
    }

    private static final class CreateOnlyClient implements SandboxClient {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static SandboxSessionStateEnvelope envelope(Manifest manifest) {
        Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
        return SandboxSessionStateEnvelope.of("stub", record, Map.of());
    }

    private static SerializedSandboxState stateFor(
        String currentAgentKey, Manifest manifest, SerializedSessionEntry entry
    ) {
        SandboxSessionStateEnvelope envelope = envelope(manifest);
        return new SerializedSandboxState(
            "stub", currentAgentKey, currentAgentKey, envelope,
            entry == null ? Map.of() : Map.of("writer", entry));
    }

    private static SerializedSessionEntry entry(Manifest manifest, boolean requiresFreshCreation) {
        return new SerializedSessionEntry(
            "stub", "writer", "writer", envelope(manifest), false, false, requiresFreshCreation);
    }

    @Test
    void nothingPersistedYieldsNoSession() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        SerializedSandboxState state = stateFor("someone-else", manifest, null);

        SandboxRuntimeManager.AgentResumeOutcome outcome =
            new SandboxRuntimeManager(new ResumingClient())
                .resumeSerializedSessionForAgent(this, "writer", "writer", state, manifest);

        assertTrue(outcome.session().isEmpty());
        assertSame(state, outcome.state(), "an absent entry leaves the state untouched");
    }

    @Test
    void aPersistedEntryIsResumedAndRegistered() {
        ResumingClient client = new ResumingClient();
        FakeSession resumed = new FakeSession();
        client.queued.add(resumed);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace").build();

        SandboxRuntimeManager.AgentResumeOutcome outcome = manager.resumeSerializedSessionForAgent(
            this, "writer", "writer", stateFor("writer", manifest, entry(manifest, false)), manifest);

        assertSame(resumed, outcome.session().orElseThrow());
        assertEquals(1, client.resumedWith.size());
        assertEquals("/workspace", client.resumedWith.get(0).root(),
            "the backend is handed the manifest the runtime vouched for");
        assertTrue(manager.ownsSession("writer"), "the runtime now holds the only live handle");
    }

    @Test
    void anEntryFlaggedForFreshCreationIsRefusedInsteadOfResumed() {
        ResumingClient client = new ResumingClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace").build();

        UserError refused = assertThrows(UserError.class, () -> manager.resumeSerializedSessionForAgent(
            this, "writer", "writer", stateFor("writer", manifest, entry(manifest, true)), manifest));

        assertTrue(refused.getMessage().contains("cannot safely replace an owned sandbox"),
            refused.getMessage());
        assertEquals(0, client.resumedWith.size(), "nothing is resumed from a stale entry");
        assertFalse(manager.ownsSession("writer"));
    }

    @Test
    void aClientWithoutResumeRefusesToRestoreAPersistedEntry() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new CreateOnlyClient());
        Manifest manifest = Manifest.builder().root("/workspace").build();

        UserError refused = assertThrows(UserError.class, () -> manager.resumeSerializedSessionForAgent(
            this, "writer", "writer", stateFor("writer", manifest, entry(manifest, false)), manifest));

        assertTrue(refused.getMessage().contains(
            "Sandbox client must implement resume() to restore sandbox session state."));
    }

    @Test
    void aTrustedManifestWithInContainerMountsDropsThePersistedEntry() {
        ResumingClient client = new ResumingClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("version", 1);
        record.put("root", "/workspace");
        record.put("entries", Map.of("data", Map.of(
            "type", "mount",
            "mountStrategy", Map.of("type", "in_container"))));
        Manifest trusted = ManifestRecords.deserialize(record);
        Manifest persisted = Manifest.builder().root("/workspace").build();

        SandboxRuntimeManager.AgentResumeOutcome outcome = manager.resumeSerializedSessionForAgent(
            this, "writer", "writer", stateFor("writer", persisted, entry(persisted, false)), trusted);

        assertTrue(outcome.session().isEmpty());
        assertNull(outcome.state(), "the entry is dropped: nothing about it can be resumed safely");
        assertEquals(0, client.resumedWith.size());
    }

    @Test
    void aFailingBackendLeavesNothingRegistered() {
        ResumingClient client = new ResumingClient();
        client.resumeFailure = new IllegalStateException("backend exploded");
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace").build();

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> manager.resumeSerializedSessionForAgent(
                this, "writer", "writer", stateFor("writer", manifest, entry(manifest, false)), manifest));

        assertEquals("backend exploded", error.getMessage());
        assertFalse(manager.ownsSession("writer"),
            "a resume that never returned a session must not be registered as owned");
    }
}
