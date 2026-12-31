package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.state.RunState;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Cleanup for a run whose sandbox work happened elsewhere: this manager holds no live session, so the
 * only thing left to act on is the persisted state. Mirrors {@code planCleanupForSerializedStateOnly}.
 */
class SandboxRuntimeSerializedCleanupTest {

    private static final class StubClient implements SandboxClient {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeSession implements SandboxSession {
        final boolean failOnClose;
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

        @Override
        public void close() {
            closeCount++;
            if (failOnClose) {
                throw new IllegalStateException("close failed");
            }
        }
    }

    private final Object owner = new Object();

    @AfterEach
    void forgetRegistry() {
        SandboxLivePreservedSessions.forget(owner);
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

    private static SandboxSessionStateEnvelope envelope(Manifest manifest) {
        Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
        return SandboxSessionStateEnvelope.of("stub", record, Map.of());
    }

    private static SerializedSandboxState state(Manifest manifest, boolean preserved) {
        SandboxSessionStateEnvelope envelope = envelope(manifest);
        SerializedSessionEntry entry = new SerializedSessionEntry(
            "stub", "writer", "writer", envelope, preserved, preserved, false);
        return new SerializedSandboxState(
            "stub", "writer", "writer", envelope, Map.of("writer", entry));
    }

    @Test
    void withoutPreservedStateTheSlotIsClearedAndNothingIsClosedDeliberately() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        RunState runState = SandboxRunStateSlot.set(
            runState("run-1"), state(manifest, false));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(), runState);

        SandboxCleanupPlan plan = manager.planCleanup(false, owner);

        assertTrue(plan.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.All,
            "the plan still says owned sessions would be closed");
        assertFalse(manager.runState().orElseThrow().hasSandboxState(),
            "state that nothing preserved is dropped rather than written back");
    }

    @Test
    void preservingKeepsThePersistedStateUntouched() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        SerializedSandboxState persisted = state(manifest, true);
        RunState runState = SandboxRunStateSlot.set(
            runState("run-2"), persisted);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(), runState);

        SandboxCleanupPlan plan = manager.planCleanup(true, owner);

        assertTrue(plan.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.None);
        assertEquals(SandboxCleanupPlan.SnapshotRetention.RETAIN, plan.snapshotRetention());
        assertTrue(manager.runState().orElseThrow().hasSandboxState(),
            "a preserved state must survive cleanup");
    }

    @Test
    void aPreservedHandleThatCannotBeClosedIsReportedInsteadOfHidden() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        SerializedSandboxState persisted = state(manifest, true);
        RunState runState = SandboxRunStateSlot.set(
            runState("run-3"), persisted);
        FakeSession session = new FakeSession(true);
        SandboxLivePreservedSessions.remember(owner, persisted, Map.of("writer", session));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(), runState);

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> manager.planCleanup(false, owner));

        assertEquals("close failed", error.getMessage());
        assertEquals(1, session.closeCount);
    }

    @Test
    void aPreservedHandleIsClosedAndItsEntryDropped() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        SerializedSandboxState persisted = state(manifest, true);
        RunState runState = SandboxRunStateSlot.set(
            runState("run-4"), persisted);
        FakeSession session = new FakeSession(false);
        SandboxLivePreservedSessions.remember(owner, persisted, Map.of("writer", session));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(), runState);

        manager.planCleanup(false, owner);

        assertEquals(1, session.closeCount, "the preserved container is closed");
        assertFalse(manager.runState().orElseThrow().hasSandboxState(),
            "nothing is preserved any more, so the state is cleared");
    }
}
