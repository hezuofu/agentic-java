package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Mirrors {@code adoptPreservedOwnedSessions} in runtime/manager.ts. */
class SandboxRuntimeAdoptPreservedSessionsTest {

    private final Object owner = new Object();

    @AfterEach
    void forgetRegistry() {
        SandboxLivePreservedSessions.resetForTests();
    }

    private static final class StubClient implements SandboxClient, SandboxResumeClient {
        private final List<SandboxSessionStateEnvelope> resumed = new ArrayList<>();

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
            resumed.add(args.state());
            return new BareSession();
        }
    }

    private static final class BareSession implements SandboxSession {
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
            throw new UnsupportedOperationException();
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {}
    }

    private static SandboxSessionStateEnvelope envelope(Map<String, Object> providerState) {
        Map<String, Object> manifest = new LinkedHashMap<>(
            ManifestRecords.serialize(Manifest.builder().build()).record());
        return SandboxSessionStateEnvelope.of("stub", manifest, providerState);
    }

    private static SerializedSandboxState stateOf(
        boolean preservedOwned, boolean reuseLive, boolean freshCreation, Map<String, Object> providerState
    ) {
        SandboxSessionStateEnvelope sessionState = envelope(providerState);
        SerializedSessionEntry entry = new SerializedSessionEntry(
            "stub", "writer", "writer", sessionState, preservedOwned, reuseLive, freshCreation);
        return new SerializedSandboxState(
            "stub", "writer", "writer", sessionState, Map.of("writer", entry));
    }

    @Test
    void resumesAPreservedEntryThroughTheClient() {
        StubClient client = new StubClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        SandboxRuntimeManager.PreservedAdoption adoption = manager.adoptPreservedOwnedSessions(
            owner, stateOf(true, false, false, Map.of("sessionId", "s1")), Manifest.builder().build());

        assertEquals(Map.of("writer", "resumed"), adoption.adoptedAgentKeys());
        assertTrue(adoption.skipped().isEmpty());
        assertEquals(1, client.resumed.size());
        assertTrue(manager.session("writer").isPresent(), "the resumed session is registered");
        assertTrue(manager.ownsSession("writer"));
    }

    @Test
    void reusesALiveHandleBeforeTouchingTheClient() {
        StubClient client = new StubClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        SerializedSandboxState state = stateOf(true, true, false, Map.of("sessionId", "s1"));
        SandboxSession live = new BareSession();
        SandboxLivePreservedSessions.remember(owner, state, Map.of("writer", live));

        SandboxRuntimeManager.PreservedAdoption adoption =
            manager.adoptPreservedOwnedSessions(owner, state, Manifest.builder().build());

        assertEquals(Map.of("writer", "live"), adoption.adoptedAgentKeys());
        assertTrue(client.resumed.isEmpty(), "a reusable live handle costs no resume");
        assertTrue(manager.session("writer").orElseThrow() == live, "the live handle is the session");
    }

    @Test
    void skipsEntriesWhoseMountAuthorityCannotBeRestored() {
        StubClient client = new StubClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        SandboxRuntimeManager.PreservedAdoption adoption = manager.adoptPreservedOwnedSessions(
            owner,
            stateOf(true, false, false, Map.of(
                "sessionId", "s1",
                MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true)),
            Manifest.builder().build());

        assertEquals(Map.of("writer", "non-resumable-mount-authority"), adoption.skippedAgentKeys());
        assertTrue(adoption.adopted().isEmpty());
        assertTrue(client.resumed.isEmpty(), "an unrestorable entry must not be resumed");
        assertTrue(manager.session("writer").isEmpty());
    }

    @Test
    void skippedEntriesRequiringFreshCreationAreNotResumed() {
        StubClient client = new StubClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        SandboxRuntimeManager.PreservedAdoption adoption = manager.adoptPreservedOwnedSessions(
            owner, stateOf(true, false, true, Map.of("sessionId", "s1")),
            Manifest.builder().build());

        assertEquals(Map.of("writer", "fresh-creation-required"), adoption.skippedAgentKeys());
        assertTrue(client.resumed.isEmpty());
    }

    @Test
    void rejectsStateFromAnotherBackend() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        SerializedSandboxState dockerState = new SerializedSandboxState(
            "docker", "writer", "writer", envelope(Map.of()), Map.of());

        UserError error = assertThrows(UserError.class,
            () -> manager.adoptPreservedOwnedSessions(owner, dockerState, null));
        assertTrue(error.getMessage().contains("does not match"));
    }
}
