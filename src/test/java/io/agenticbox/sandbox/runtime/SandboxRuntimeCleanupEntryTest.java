package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.state.RunState;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Mirrors the {@code cleanup} entry of {@code runtime/manager.ts}: plan, close, then release. */
class SandboxRuntimeCleanupEntryTest {

    private static final class FakeSession
        implements SandboxSession, io.agenticbox.sandbox.session.SandboxSessionStateProvider {
        private final boolean failOnClose;
        int closeCount;

        FakeSession(boolean failOnClose) {
            this.failOnClose = failOnClose;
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

        private io.agenticbox.sandbox.session.SandboxSessionStateEnvelope envelope = null;

        void state(io.agenticbox.sandbox.manifest.Manifest manifest) {
            Map<String, Object> record = new LinkedHashMap<>(
                io.agenticbox.sandbox.manifest.ManifestRecords.serialize(manifest).record());
            this.envelope = io.agenticbox.sandbox.session.SandboxSessionStateEnvelope.of(
                "stub", record, Map.of());
        }

        @Override
        public io.agenticbox.sandbox.session.SandboxSessionStateEnvelope stateEnvelope() {
            return envelope;
        }

        @Override
        public void close() {
            closeCount++;
            if (failOnClose) {
                throw new IllegalStateException("container is gone");
            }
        }
    }

    private static final class StubClient implements SandboxClient {
        private final SandboxSession next;

        StubClient(SandboxSession next) {
            this.next = next;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public boolean canSerializeSessionState() {
            return true;
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            return next;
        }
    }

    private static RunState runState(String runId) {
        return new RunState(
            io.agenticbox.state.RunStateSchema.CURRENT_SCHEMA_VERSION,
            io.agenticbox.state.RunStateSchema.JAVA_STATE_DIALECT,
            "config-1",
            runId,
            10,
            2,
            1,
            RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION,
            "session-1",
            3L,
            List.of(io.agenticbox.Model.Item.user("hi")),
            new io.agenticbox.state.PendingSessionWrite.CompactionPending("session-1", 0, 1, null, null),
            List.of("call-1"),
            new io.agenticbox.Model.Usage(1, 10, 20),
            List.<io.agenticbox.tool.ToolGuardrails.InputResult>of(),
            List.<io.agenticbox.tool.ToolGuardrails.OutputResult>of(),
            List.<io.agenticbox.guardrail.Guardrails.InputResult>of(),
            List.<io.agenticbox.guardrail.Guardrails.OutputResult>of(),
            Map.of(),
            Map.of(),
            List.of(new RunState.Frame("writer",
                List.of(io.agenticbox.Model.Item.user("hi")),
                List.of(io.agenticbox.Model.Item.user("next")), 0)),
            "resp-1",
            "conv-1");
    }

    private final Object owner = new Object();

    @AfterEach
    void cleanRegistry() {
        SandboxAgentKeyRegistry.resetForTests();
        SandboxLivePreservedSessions.forget(owner);
        SandboxRunStateIdentities.resetForTests();
    }

    @Test
    void cleanupClosesTheOwnedSessionAndReleasesEverything() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        RunState state = runState("run-1");
        FakeSession session = new FakeSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session), state);
        Object agent = new Object();
        manager.acquireAgent(agent, "writer");
        manager.ensureSession("writer", "writer", manifest);

        SandboxCleanupResult result = manager.cleanup(false, owner);

        assertEquals(1, session.closeCount);
        assertEquals(java.util.Set.of("writer"), result.closedAgentKeys());
        assertTrue(manager.session("writer").isEmpty(), "a closed session must not stay reachable");
        assertTrue(manager.acquiredAgentIdentities().isEmpty(), "the claim is released with the turn");
        assertEquals(0, manager.preparedAgentCount());
    }

    @Test
    void preservingOwnedSessionsKeepsTheSandboxAlive() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        RunState state = runState("run-2");
        FakeSession session = new FakeSession(false);
        session.state(manifest);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session), state);
        manager.ensureSession("writer", "writer", manifest);

        manager.cleanup(true, owner);

        assertEquals(0, session.closeCount, "a preserved session stays running for the next turn");
        assertTrue(manager.session("writer").isEmpty(),
            "the manager forgets the handle; the persisted state is what carries it forward");
        SerializedSandboxState stored = SandboxRunStateSlot.get(manager.runState().orElseThrow())
            .orElseThrow();
        assertTrue(stored.hasPreservedOwnedSessions());
        assertTrue(SandboxRunStateIdentities.get(manager.runState().orElseThrow()).isPresent(),
            "the identities survive so the next turn reuses the same keys");
    }

    @Test
    void aCloseFailureKeepsTheHandlesSoNothingIsOrphaned() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        FakeSession session = new FakeSession(true);
        session.state(manifest);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));
        manager.ensureSession("writer", "writer", manifest);

        // A single failure is surfaced as itself, exactly like the reference's helper.
        IllegalStateException refused = org.junit.jupiter.api.Assertions.assertThrows(
            IllegalStateException.class, () -> manager.cleanup(false, owner));

        assertEquals("container is gone", refused.getMessage());
        assertTrue(manager.session("writer").isPresent(),
            "the session may still be live, so its record has to survive");
        assertTrue(manager.acquiredAgentIdentities().isEmpty(),
            "releasing claims still happens, or the run would hold them forever");
        assertEquals(0, manager.preparedAgentCount());
    }

    @Test
    void cleanupWithNothingToDoStillReleasesClaims() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(null));
        Object agent = new Object();
        manager.acquireAgent(agent, "writer");
        assertFalse(manager.acquiredAgentIdentities().isEmpty());

        SandboxCleanupResult result = manager.cleanup(false, owner);

        assertNotNull(result);
        assertTrue(result.closedAgentKeys().isEmpty());
        assertTrue(manager.acquiredAgentIdentities().isEmpty());
    }

    @Test
    void aSerializedStateCreatedElsewhereIsActedOnWithoutLiveSessions() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        RunState state = SandboxRunStateSlot.set(runState("run-3"), serialized(manifest));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(null), state);

        SandboxCleanupResult result = manager.cleanup(false, owner);

        assertTrue(result.closedAgentKeys().isEmpty(), "nothing live to close");
        assertTrue(SandboxRunStateSlot.get(manager.runState().orElseThrow()).isEmpty(),
            "the slot of a run with nothing preserved is cleared");
    }

    @Test
    void aSessionSharedByTwoKeysIsClosedOnce() {
        FakeSession session = new FakeSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));
        manager.adoptSession("a", "a", session, true);
        manager.adoptSession("b", "b", session, true);

        SandboxCleanupResult result = manager.executeCleanupPlan(manager.planCleanup(false));

        assertEquals(1, session.closeCount,
            "one container registered under two keys is still one container");
        assertEquals(java.util.Set.of("a", "b"), result.closedAgentKeys(),
            "both keys are reported closed, because both pointed at that session");
    }

    @Test
    void aDeferredErrorIsRaisedOnlyAfterThePlanRan() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        FakeSession session = new FakeSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));
        manager.ensureSession("writer", "writer", manifest);
        IllegalStateException deferred = new IllegalStateException("adoption failed");
        SandboxCleanupPlan plan = new SandboxCleanupPlan(
            new SandboxCleanupPlan.CloseTarget.All(),
            false,
            false,
            SandboxCleanupPlan.SnapshotRetention.DELETE,
            deferred);

        IllegalStateException raised = org.junit.jupiter.api.Assertions.assertThrows(
            IllegalStateException.class, () -> manager.executeCleanupPlan(plan));

        assertEquals(deferred, raised);
        assertEquals(1, session.closeCount,
            "the plan is carried out before the deferred failure is reported");
    }

    private static SerializedSandboxState serialized(Manifest manifest) {
        Map<String, Object> record = new LinkedHashMap<>(
            io.agenticbox.sandbox.manifest.ManifestRecords.serialize(manifest).record());
        io.agenticbox.sandbox.session.SandboxSessionStateEnvelope envelope =
            io.agenticbox.sandbox.session.SandboxSessionStateEnvelope.of("stub", record, Map.of());
        SerializedSessionEntry entry = new SerializedSessionEntry(
            "stub", "writer", "writer", envelope, false, false, false);
        return new SerializedSandboxState(
            "stub", "writer", "writer", envelope, Map.of("writer", entry));
    }
}
