package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SandboxRuntimeManagerTest {

    /** Records how many sessions were created and which ones were closed. */
    private static final class FakeClient implements SandboxClient {
        private final List<String> createdIds = new ArrayList<>();
        private boolean failCreate;
        private boolean failClose;

        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            if (failCreate) {
                throw new IllegalStateException("provider unavailable");
            }
            String id = "session-" + (createdIds.size() + 1);
            createdIds.add(id);
            return new FakeSession(id, () -> {
                if (failClose) {
                    throw new IllegalStateException("close failed for " + id);
                }
            });
        }
    }

    private record FakeSession(String id, Runnable onClose) implements SandboxSession {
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
        public void close() {
            onClose.run();
        }
    }

    @Test
    void resumeRequiresClientSupportAndSaysSo() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        SandboxSessionStateEnvelope state = new StatefulSession("s1").stateEnvelope();

        UserError error = assertThrows(
            UserError.class,
            () -> manager.resumeSession("a", "a", state, null)
        );
        assertTrue(error.getMessage().contains("does not support resuming"));
    }

    @Test
    void resumeRefusesNonResumableAuthority() {
        FakeResumeClient client = new FakeResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        SandboxSessionStateEnvelope state = new SandboxSessionStateEnvelope(
            io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT,
            "fake",
            false,
            Map.of(),
            null,
            null,
            null,
            true,
            Map.of(),
            Map.of(io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true)
        );

        UserError error = assertThrows(
            UserError.class,
            () -> manager.resumeSession("a", "a", state, null)
        );
        assertTrue(error.getMessage().contains("cannot be resumed"));
        assertEquals(0, client.resumeCalls);
    }

    @Test
    void resumeRegistersOwnedSessionAndSerializesAsLive() {
        FakeResumeClient client = new FakeResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        SandboxSession resumed = manager.resumeSession(
            "a", "a", new StatefulSession("old").stateEnvelope(), Manifest.create()
        );

        assertSame(resumed, manager.session("a").orElseThrow());
        assertTrue(manager.ownsSession("a"));
        assertEquals(1, client.resumeCalls);
        SerializedSandboxState serialized = manager.serializeState("a").orElseThrow();
        assertTrue(serialized.sessionsByAgent().get("a").reuseLiveSession());
    }

    @Test
    void resumeRejectsManifestDriftBeforeCallingClient() {
        FakeResumeClient client = new FakeResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest trusted = Manifest.builder().root("/workspace").build();
        Manifest requested = Manifest.builder().root("/workspace")
            .putEntry("data", new io.agenticbox.sandbox.entries.MountEntry(
                io.agenticbox.sandbox.entries.EntryCommon.empty(), "/host", "/data", true,
                new io.agenticbox.sandbox.entries.MountStrategy("local_bind", Map.of()),
                "local", Map.of(), Map.of()))
            .build();

        UserError error = assertThrows(
            UserError.class,
            () -> manager.resumeSession(
                "a", "a", new StatefulSession("old").stateEnvelope(), requested, trusted)
        );
        assertTrue(error.getMessage().contains("added mount"));
        assertEquals(0, client.resumeCalls);
    }

    @Test
    void resumeRejectsMissingState() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeResumeClient());
        assertThrows(UserError.class, () -> manager.resumeSession("a", "a", null, null));
        assertThrows(UserError.class, () -> manager.resumeSession(" ", "a", null, null));
    }

    /** A client that can reattach to a session. */
    private static final class FakeResumeClient implements SandboxClient, SandboxResumeClient {
        private int resumeCalls;

        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            return new StatefulSession("created");
        }

        @Override
        public SandboxSession resume(ResumeArgs args) {
            resumeCalls++;
            return new StatefulSession("resumed");
        }
    }

    @Test
    void prepareAgentReusesSessionAndRunsCapabilitiesInOrder() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        FakeCapability first = new FakeCapability("first", false);
        FakeCapability memory = new FakeCapability("memory", true);

        SandboxPreparedAgent prepared = manager.prepareAgent(
            "researcher", null, null, List.of(first, memory), List.of("seed"));

        assertEquals("researcher", prepared.agentKey());
        assertTrue(manager.session("researcher").isPresent());
        assertSame(prepared.session(), manager.session("researcher").orElseThrow());
        assertEquals(List.of("seed", "first", "memory"), prepared.input());
        assertNotNull(prepared.activeMemory());
        assertSame(memory, prepared.activeMemory().capability());
        assertSame(prepared.session(), prepared.activeMemory().session());
    }

    @Test
    void prepareAgentSecondTurnReusesTheSameSession() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        SandboxPreparedAgent first = manager.prepareAgentForKey(
            "a", "a", null, null, List.of(), List.of());
        SandboxPreparedAgent second = manager.prepareAgentForKey(
            "a", "a", null, null, List.of(), List.of());

        assertSame(first.session(), second.session());
    }

    @Test
    void prepareAgentAllocatesDistinctKeysForSameName() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());

        SandboxPreparedAgent first = manager.prepareAgent("coder", null, null, List.of(), List.of());
        SandboxPreparedAgent second = manager.prepareAgent("coder", null, null, List.of(), List.of());

        assertEquals("coder", first.agentKey());
        assertEquals("coder_2", second.agentKey());
    }

    @Test
    void prepareAgentWithoutMemoryHasNoActiveMemory() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());

        SandboxPreparedAgent prepared = manager.prepareAgent(
            "plain", null, null, List.of(new FakeCapability("noop", false)), List.of());

        assertNull(prepared.activeMemory());
    }

    @Test
    void prepareAgentRejectsInaccessibleWorkspaceRoot() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        Manifest manifest = Manifest.builder().root("/missing").build();
        StatefulSession session = new StatefulSession("s1");
        session.existingPaths = Set.of("/workspace");

        manager.adoptSession("a", "a", session, true);

        assertThrows(
            io.agenticbox.sandbox.error.SandboxWorkspaceRootNotFoundError.class,
            () -> manager.prepareAgentForKey("a", "a", manifest, null, List.of(), List.of())
        );
    }

    @Test
    void prepareAgentAcceptsAccessibleWorkspaceRoot() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        Manifest manifest = Manifest.builder().root("/workspace").build();
        StatefulSession session = new StatefulSession("s1");
        session.existingPaths = Set.of("/workspace");

        manager.adoptSession("a", "a", session, true);

        SandboxPreparedAgent prepared = manager.prepareAgentForKey(
            "a", "a", manifest, "1000:1000", List.of(), List.of());

        assertSame(session, prepared.session());
    }

    private static final class FakeCapability implements SandboxCapability {
        private final String tag;
        private final boolean memory;

        FakeCapability(String tag, boolean memory) {
            this.tag = tag;
            this.memory = memory;
        }

        @Override
        public <T> List<T> processContext(List<T> input) {
            List<T> output = new ArrayList<>(input);
            @SuppressWarnings("unchecked")
            T value = (T) tag;
            output.add(value);
            return output;
        }

        @Override
        public boolean isMemory() {
            return memory;
        }
    }

    @Test
    void cleanupWithoutPreservationClosesEverythingAndDeletesSnapshots() {
        FakeResumeClient client = new FakeResumeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        StatefulSession first = new StatefulSession("s1");
        StatefulSession second = new StatefulSession("s2");
        manager.adoptSession("a", "a", first, true);
        manager.adoptSession("b", "b", second, true);

        SandboxCleanupPlan plan = manager.planCleanup(false);
        assertInstanceOf(SandboxCleanupPlan.CloseTarget.All.class, plan.closeTarget());
        assertEquals(SandboxCleanupPlan.SnapshotRetention.DELETE, plan.snapshotRetention());
        assertTrue(plan.forgetLivePreservedSessions());

        SandboxCleanupResult result = manager.executeCleanupPlan(plan);
        assertEquals(Set.of("a", "b"), result.closedAgentKeys());
        assertTrue(first.closed);
        assertTrue(second.closed);
        assertEquals(0, manager.session("a").stream().count());
        assertTrue(manager.agentKeys().isEmpty());
    }

    @Test
    void cleanupPreservingKeepsPersistableAndClosesTheRest() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StatefulSession persistable = new StatefulSession("s1");
        SandboxSession opaque = new OpaqueSession();
        manager.adoptSession("a", "a", persistable, true);
        manager.adoptSession("b", "b", opaque, true);

        SandboxCleanupPlan plan = manager.planCleanup(true);
        assertInstanceOf(SandboxCleanupPlan.CloseTarget.Keys.class, plan.closeTarget());
        assertEquals(Set.of("b"), ((SandboxCleanupPlan.CloseTarget.Keys) plan.closeTarget()).agentKeys());
        assertEquals(SandboxCleanupPlan.SnapshotRetention.RETAIN, plan.snapshotRetention());
        assertTrue(plan.removeFreshCreationSessionsFromSandboxState());
        assertFalse(plan.forgetLivePreservedSessions());

        SandboxCleanupResult result = manager.executeCleanupPlan(plan);
        assertEquals(Set.of("b"), result.closedAgentKeys());
        assertFalse(persistable.closed);
        assertTrue(manager.session("a").isPresent());
        assertTrue(manager.session("b").isEmpty());
        assertTrue(manager.ownsSession("a"));
        assertFalse(manager.ownsSession("b"));
    }

    @Test
    void cleanupPreservingEverythingClosesNothing() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StatefulSession session = new StatefulSession("s1");
        manager.adoptSession("a", "a", session, true);

        SandboxCleanupPlan plan = manager.planCleanup(true);
        assertInstanceOf(SandboxCleanupPlan.CloseTarget.None.class, plan.closeTarget());

        SandboxCleanupResult result = manager.executeCleanupPlan(plan);
        assertTrue(result.closedAgentKeys().isEmpty());
        assertFalse(session.closed);
        assertEquals(SandboxCleanupPlan.SnapshotRetention.RETAIN, result.snapshotRetention());
    }

    @Test
    void cleanupPreservingNothingPersistableFallsBackToClosingAll() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        OpaqueSession session = new OpaqueSession();
        manager.adoptSession("a", "a", session, true);

        SandboxCleanupPlan plan = manager.planCleanup(true);
        assertInstanceOf(SandboxCleanupPlan.CloseTarget.All.class, plan.closeTarget());
        assertNotNull(plan.deferredError());
        assertTrue(plan.deferredError().getMessage().contains("persisted"));
        assertEquals(SandboxCleanupPlan.SnapshotRetention.DELETE, plan.snapshotRetention());

        // The deferred failure is raised after the plan ran, exactly like the reference.
        io.agenticbox.sandbox.error.SandboxLifecycleError raised =
            assertThrows(io.agenticbox.sandbox.error.SandboxLifecycleError.class,
                () -> manager.executeCleanupPlan(plan));
        assertTrue(raised.getMessage().contains("persisted"));
        assertTrue(session.closed, "the plan still ran before the failure was reported");
    }

    @Test
    void cleanupCollectsCloseFailuresAndStillForgetsRegistry() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        manager.adoptSession("a", "a", new StatefulSession("s1"), true);
        manager.adoptSession("b", "b", new FailingCloseSession(), true);

        SandboxCleanupResult result = manager.executeCleanupPlan(manager.planCleanup(false));

        assertEquals(Set.of("a"), result.closedAgentKeys());
        assertTrue(result.hasCloseErrors());
        assertTrue(result.closeErrors().get("b").getMessage().contains("boom"));
        // A session whose close failed may still be live, so its record survives: dropping it would
        // lose the only handle that could close it later.
        assertTrue(manager.session("b").isPresent());
        assertTrue(manager.agentKeys().isEmpty());
    }

    @Test
    void cleanupLeavesNonOwnedSessionsRunning() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StatefulSession borrowed = new StatefulSession("borrowed");
        manager.adoptSession("a", "a", borrowed, false);

        SandboxCleanupResult result = manager.executeCleanupPlan(manager.planCleanup(false));

        assertTrue(result.closedAgentKeys().isEmpty());
        assertFalse(borrowed.closed);
    }

    @Test
    void nullPlanFallsBackToNonPreservingCleanup() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StatefulSession session = new StatefulSession("s1");
        manager.adoptSession("a", "a", session, true);

        manager.executeCleanupPlan(null);

        assertTrue(session.closed);
    }

    private abstract static class SessionStub implements SandboxSession {
        boolean closed;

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
        public java.util.List<SandboxDirectoryEntry> listDirectory(String path) {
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
            closed = true;
        }
    }

    /** No state channel: cannot be persisted, so cleanup must not try to preserve it. */
    private static final class OpaqueSession extends SessionStub {}

    private static final class FailingCloseSession extends SessionStub {
        @Override
        public void close() {
            throw new IllegalStateException("boom");
        }
    }

    @Test
    void agentKeysAreAllocatedWithoutCollision() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());

        assertEquals("researcher", manager.allocateAgentKey("researcher"));
        assertEquals("researcher_2", manager.allocateAgentKey("researcher"));
        assertEquals("researcher_3", manager.allocateAgentKey("researcher"));
        assertEquals("agent", manager.allocateAgentKey(null));
    }

    @Test
    void ensureSessionCreatesOnceAndReusesPerAgentKey() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        SandboxSession first = manager.ensureSession("researcher", "researcher", null);
        SandboxSession second = manager.ensureSession("researcher", "researcher", null);

        assertSame(first, second, "a second turn must reuse the live session");
        assertEquals(1, client.createdIds.size());
        assertEquals("researcher", manager.sessionAgentNames().get("researcher"));
        assertEquals("researcher", manager.currentAgentKey().orElseThrow());
    }

    @Test
    void ensureSessionCreatesDistinctSessionsPerAgent() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        manager.ensureSession("a", "a", null);
        manager.ensureSession("b", "b", null);

        assertEquals(2, client.createdIds.size());
        assertEquals(Set.of("a", "b"), manager.agentKeys());
    }

    @Test
    void failedCreationRegistersNothingSoRetryIsClean() {
        FakeClient client = new FakeClient();
        client.failCreate = true;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        assertThrows(IllegalStateException.class, () -> manager.ensureSession("a", "a", null));
        assertTrue(manager.session("a").isEmpty());
        assertFalse(manager.ownsSession("a"));

        client.failCreate = false;
        SandboxSession session = manager.ensureSession("a", "a", null);
        assertSame(session, manager.session("a").orElseThrow());
        assertEquals(1, client.createdIds.size());
    }

    @Test
    void missingAgentKeyIsRejected() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        assertThrows(UserError.class, () -> manager.ensureSession(" ", "a", null));
    }

    @Test
    void closeOwnedSessionsClosesCreatedButLeavesAdoptedRunning() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.ensureSession("owned", "owned", null);

        FakeSession provided = new FakeSession("provided", () -> fail("provided must not be closed"));
        manager.adoptSession("provided", "provided", provided, false);

        assertEquals(Map.of(), manager.closeOwnedSessions());
        assertTrue(manager.session("provided").isPresent(), "non-owned session stays registered");
        assertTrue(manager.session("owned").isEmpty());
        assertTrue(manager.currentAgentKey().isEmpty());
    }

    @Test
    void closeFailuresAreReportedWithoutStoppingCleanup() {
        FakeClient client = new FakeClient();
        client.failClose = true;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.ensureSession("a", "a", null);
        manager.ensureSession("b", "b", null);

        Map<String, RuntimeException> failures = manager.closeOwnedSessions();

        assertEquals(Set.of("a", "b"), failures.keySet());
        assertTrue(manager.session("a").isEmpty(), "registry is cleared even when closing fails");
    }

    @Test
    void detachRemovesRegistrationWithoutClosing() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.ensureSession("a", "a", null);

        assertTrue(manager.detachSession("a").isPresent());
        assertTrue(manager.session("a").isEmpty());
        assertFalse(manager.ownsSession("a"));
    }

    @Test
    void serializeStateSkipsSessionsWithoutStateChannel() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        manager.ensureSession("a", "a", null);

        assertTrue(manager.serializeState("a").isEmpty(),
            "a session that cannot expose state must not be serialized with placeholder fields");
        assertTrue(manager.serializeState(null).isEmpty());
        assertTrue(manager.serializeState("missing").isEmpty());
    }

    @Test
    void serializeStateUsesProviderEnvelopes() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StatefulSession session = new StatefulSession("session-x");
        manager.adoptSession("a", "alpha", session, true);

        SerializedSandboxState state = manager.serializeState("a").orElseThrow();

        assertEquals("a", state.currentAgentKey());
        assertEquals("alpha", state.currentAgentName());
        assertEquals("fake", state.backendId());
        assertEquals(Set.of("a"), state.sessionsByAgent().keySet());
        assertEquals("container-x", state.sessionState().providerState().get("containerId"));
        assertTrue(state.sessionsByAgent().get("a").reuseLiveSession());
        assertFalse(state.sessionsByAgent().get("a").requiresFreshCreation());
    }

    @Test
    void serializedStateSurvivesJsonRoundTrip() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        manager.adoptSession("a", "alpha", new StatefulSession("session-x"), true);
        SerializedSandboxState serialized = manager.serializeState("a").orElseThrow();

        SerializedSandboxState restored = SerializedSandboxState.fromJson(serialized.toJson());

        assertEquals(serialized.toJson(), restored.toJson());
        assertEquals("session-x", restored.sessionState().providerState().get("sessionId"));
    }

    private static final class StatefulSession implements SandboxSession,
        io.agenticbox.sandbox.session.SandboxSessionStateProvider {
        private final String id;
        private boolean closed;
        private Set<String> existingPaths;

        StatefulSession(String id) {
            this.id = id;
        }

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
            return existingPaths == null || existingPaths.contains(path);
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
            closed = true;
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            return new SandboxSessionStateEnvelope(
                io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT,
                "fake",
                false,
                Map.of(),
                null,
                null,
                null,
                true,
                Map.of(),
                Map.of("sessionId", id, "containerId", "container-x")
            );
        }
    }
}
