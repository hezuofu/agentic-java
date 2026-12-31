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
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.SandboxSession;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Whether a preserved live handle may be reused: the handle still runs with the authority it was
 * created under, so reuse must be revalidated instead of assumed.
 */
class SandboxRuntimeLiveReuseTest {

    private static final Object OWNER = new Object();

    @AfterEach
    void resetRegistry() {
        SandboxLivePreservedSessions.resetForTests();
    }

    private static Manifest manifest(Map<String, String> environment, MountEntry mount) {
        Manifest.Builder builder = Manifest.builder().root("/workspace");
        environment.forEach(builder::putEnvironment);
        if (mount != null) {
            builder.putEntry("bucket", mount);
        }
        return builder.build();
    }

    private static MountEntry mount(String mountPath, String strategy) {
        return new MountEntry(EntryCommon.empty(), null, mountPath, Boolean.TRUE,
            new MountStrategy(strategy, Map.of()), "local", Map.of(), Map.of());
    }

    private static SerializedSessionEntry entry(String agentKey, Manifest manifest, boolean preserved,
                                                boolean requiresFreshCreation) {
        return entry("stub", agentKey, manifest, preserved, requiresFreshCreation);
    }

    private static SerializedSessionEntry entry(String backendId, String agentKey, Manifest manifest,
                                                boolean preserved, boolean requiresFreshCreation) {
        Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
        return new SerializedSessionEntry(
            backendId, agentKey, agentKey,
            io.agenticbox.sandbox.session.SandboxSessionStateEnvelope.of("stub", record, Map.of()),
            preserved, true, requiresFreshCreation);
    }

    /** Client whose backend id and reuse-rejection semantics are controllable. */
    private static class RecordingClient implements SandboxClient {
        private final String backendId;
        private final boolean freshCreationOnRejection;
        private final boolean preparesEnvironment;

        RecordingClient() {
            this("stub", false, false);
        }

        RecordingClient(String backendId, boolean freshCreationOnRejection, boolean preparesEnvironment) {
            this.backendId = backendId;
            this.freshCreationOnRejection = freshCreationOnRejection;
            this.preparesEnvironment = preparesEnvironment;
        }

        @Override
        public String backendId() {
            return backendId;
        }

        @Override
        public boolean preparesEnvironment() {
            return preparesEnvironment;
        }

        @Override
        public boolean preservedOwnedSessionReuseRejectionRequiresFreshCreation() {
            return freshCreationOnRejection;
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    /** Session that records whether it was closed and can be marked as unusable. */
    private static final class RecordingSession implements SandboxSession {
        boolean closed;
        int closeCount;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public io.agenticbox.sandbox.session.SandboxExecResult execCommand(
            io.agenticbox.sandbox.session.ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeFile(String path, byte[] content) {}

        @Override
        public List<io.agenticbox.sandbox.session.SandboxDirectoryEntry> listDirectory(String path) {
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
            closed = true;
            closeCount++;
        }
    }

    @Test
    void noLiveHandleMeansNoDecision() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient());
        Manifest trusted = manifest(Map.of(), null);

        assertTrue(manager.inspectLivePreservedOwnedSessionReuse(
            OWNER, "writer", entry("writer", trusted, true, false), null, trusted, false).isEmpty());
    }

    @Test
    void aMatchingHandleIsReusable() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient());
        Manifest trusted = manifest(Map.of("TOKEN", "v"), null);
        SerializedSessionEntry persisted = entry("writer", trusted, true, false);
        RecordingSession session = new RecordingSession();
        SandboxLivePreservedSessions.remember(OWNER, persistedState("writer", persisted),
            Map.of("writer", session));

        Optional<SandboxRuntimeManager.LiveReuseDecision> decision = manager.inspectLivePreservedOwnedSessionReuse(
            OWNER, "writer", persisted, trusted, trusted, false);

        assertTrue(decision.orElseThrow().reusable());
        assertFalse(decision.get().mountAuthorityChanged());
        assertFalse(session.closed, "a reusable handle is left running");
    }

    @Test
    void aHandleWhoseMountAuthorityDriftedIsRejectedAndMustBeRecreated() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient());
        Manifest liveManifest = manifest(Map.of(), mount("/mnt/bucket", "local_bind"));
        Manifest trusted = manifest(Map.of(), mount("/mnt/other", "local_bind"));
        SerializedSessionEntry persisted = entry("writer", liveManifest, true, false);
        RecordingSession session = new RecordingSession();
        SandboxLivePreservedSessions.remember(OWNER, persistedState("writer", persisted), Map.of("writer", session));

        SandboxRuntimeManager.LiveReuseDecision decision = manager.inspectLivePreservedOwnedSessionReuse(
            OWNER, "writer", persisted, liveManifest, trusted, false).orElseThrow();

        assertFalse(decision.reusable());
        assertTrue(decision.mountAuthorityChanged(),
            "a different mount path means the handle cannot serve this configuration at all");
        assertTrue(SandboxLivePreservedSessions.hasRejected(OWNER), "the handle is recorded as rejected");
    }

    @Test
    void noTrustedManifestAtAllRejectsTheHandle() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient());
        Manifest persistedManifest = manifest(Map.of(), null);
        SerializedSessionEntry persisted = entry("writer", persistedManifest, true, false);
        RecordingSession session = new RecordingSession();
        SandboxLivePreservedSessions.remember(OWNER, persistedState("writer", persisted), Map.of("writer", session));

        SandboxRuntimeManager.LiveReuseDecision decision = manager.inspectLivePreservedOwnedSessionReuse(
            OWNER, "writer", persisted, persistedManifest, null, false).orElseThrow();

        assertFalse(decision.reusable());
        assertTrue(decision.mountAuthorityChanged(),
            "without trusted configuration there is nothing the handle can be validated against");
    }

    @Test
    void anUnsafeStateRejectsTheHandleAndNeedsAFreshCreation() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient());
        Manifest trusted = manifest(Map.of(), null);
        SerializedSessionEntry persisted = entry("writer", trusted, true, false);
        RecordingSession session = new RecordingSession();
        SandboxLivePreservedSessions.remember(OWNER, persistedState("writer", persisted), Map.of("writer", session));
        io.agenticbox.sandbox.mount.SandboxStateAccess.markUnsafe(persisted.sessionState());

        SandboxRuntimeManager.LiveReuseDecision decision = manager.inspectLivePreservedOwnedSessionReuse(
            OWNER, "writer", persisted, trusted, trusted, false).orElseThrow();

        assertFalse(decision.reusable());
        assertTrue(decision.mountAuthorityChanged(),
            "a state whose privileged transition failed must be thrown away, not inspected");
    }

    @Test
    void dockerStateThatDropsAnEnvironmentVariableIsSkippedNotRecreated() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient("docker", false, false));
        Manifest liveManifest = manifest(Map.of("TOKEN", "old"), null);
        Manifest trusted = manifest(Map.of(), null);
        SerializedSessionEntry persisted = entry("docker", "writer", liveManifest, true, false);
        RecordingSession session = new RecordingSession();
        SandboxLivePreservedSessions.remember(OWNER, persistedState("docker", "writer", persisted),
            Map.of("writer", session));

        SandboxRuntimeManager.LiveReuseDecision decision = manager.inspectLivePreservedOwnedSessionReuse(
            OWNER, "writer", persisted, liveManifest, trusted, false).orElseThrow();

        assertFalse(decision.reusable());
        assertFalse(decision.mountAuthorityChanged(),
            "the container itself is still valid; only this handle cannot serve the new configuration");
    }

    @Test
    void dockerWithoutATrustedManifestIsRefusedOutright() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient("docker", false, false));
        Manifest persistedManifest = manifest(Map.of(), null);
        SerializedSessionEntry persisted = entry("docker", "writer", persistedManifest, true, false);
        SandboxLivePreservedSessions.remember(OWNER, persistedState("docker", "writer", persisted),
            Map.of("writer", new RecordingSession()));

        UserError error = assertThrows(UserError.class,
            () -> manager.inspectLivePreservedOwnedSessionReuse(
                OWNER, "writer", persisted, persistedManifest, null, false));
        assertTrue(error.getMessage().contains("Docker RunState resume requires a current trusted manifest"),
            error.getMessage());
    }

    @Test
    void anAlreadyRejectedHandleKeepsTheVerdictCarriedByTheClientPolicy() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient("stub", true, false));
        Manifest trusted = manifest(Map.of(), null);
        SerializedSessionEntry persisted = entry("writer", trusted, true, false);
        RecordingSession session = new RecordingSession();
        SandboxLivePreservedSessions.remember(OWNER, persistedState("writer", persisted), Map.of("writer", session));
        SandboxLivePreservedSessions.rejectHandle(OWNER, session);

        SandboxRuntimeManager.LiveReuseDecision decision = manager.inspectLivePreservedOwnedSessionReuse(
            OWNER, "writer", persisted, trusted, trusted, false).orElseThrow();

        assertFalse(decision.reusable());
        assertTrue(decision.mountAuthorityChanged(),
            "a backend that cannot rebuild a rejected handle still forces a fresh creation");
    }

    @Test
    void discardingClosesTheHandleFlagsItsEntriesAndForgetsIt() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient());
        Manifest trusted = manifest(Map.of(), null);
        SerializedSessionEntry persisted = entry("writer", trusted, true, false);
        RecordingSession session = new RecordingSession();
        SerializedSandboxState state = persistedState("writer", persisted);
        SandboxLivePreservedSessions.remember(OWNER, state, Map.of("writer", session));
        manager.adoptSession("writer", "writer", session, true);

        SandboxRuntimeManager.LiveReuseDecision decision = new SandboxRuntimeManager.LiveReuseDecision(
            SandboxLivePreservedSessions.entries(OWNER).get(0), false, true);
        SerializedSandboxState updated = manager.discardLiveSessionWithChangedMountAuthority(
            OWNER, decision, state);

        assertTrue(session.closed, "the stale handle must not stay open");
        assertEquals(1, session.closeCount);
        assertFalse(manager.ownsSession("writer"), "the agent key no longer maps to a live handle");
        assertTrue(updated.entryForAgent("writer").orElseThrow().requiresFreshCreation(),
            "the persisted entry must not be resumed later under stale authority");
        assertFalse(SandboxLivePreservedSessions.livePreservedSession(
            OWNER, "stub", "writer", persisted).isPresent(), "the handle is forgotten from the registry");
    }

    @Test
    void discardingNothingChangesNothing() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient());
        SerializedSandboxState state = persistedState("writer", entry("writer", manifest(Map.of(), null), true, false));

        assertSame(state, manager.discardLiveSessionWithChangedMountAuthority(OWNER, null, state));
        assertNull(manager.discardLiveSessionWithChangedMountAuthority(OWNER, null, null));
    }

    @Test
    void adoptionRefusesAHandleWhoseAuthorityDrifted() {
        RecordingClient client = new RecordingClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest liveManifest = manifest(Map.of(), mount("/mnt/bucket", "local_bind"));
        Manifest trusted = manifest(Map.of(), mount("/mnt/other", "local_bind"));
        SerializedSessionEntry persisted = entry("writer", liveManifest, true, false);
        RecordingSession session = new RecordingSession();
        SerializedSandboxState state = persistedState("writer", persisted);
        SandboxLivePreservedSessions.remember(OWNER, state, Map.of("writer", session));

        SandboxRuntimeManager.PreservedAdoption adoption =
            manager.adoptPreservedOwnedSessions(OWNER, state, trusted);

        assertEquals(Map.of("writer", "live-mount-authority-changed"), adoption.skippedAgentKeys());
        assertTrue(adoption.adoptedAgentKeys().isEmpty());
        assertTrue(session.closed, "adoption discards the stale handle instead of adopting it");
        assertFalse(manager.ownsSession("writer"));
    }

    private static SerializedSandboxState persistedState(String agentKey, SerializedSessionEntry entry) {
        return persistedState("stub", agentKey, entry);
    }

    private static SerializedSandboxState persistedState(String backendId, String agentKey,
                                                        SerializedSessionEntry entry) {
        return new SerializedSandboxState(
            backendId, agentKey, agentKey, entry.sessionState(),
            Map.of(agentKey, entry));
    }

    @SuppressWarnings("unused")
    private static Set<String> keys() {
        return Set.of("writer");
    }
}
