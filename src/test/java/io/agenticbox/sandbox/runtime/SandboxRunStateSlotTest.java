package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.guardrail.Guardrails;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import io.agenticbox.state.PendingSessionWrite;
import io.agenticbox.state.RunState;
import io.agenticbox.state.RunStateSchema;
import io.agenticbox.tool.ToolGuardrails;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Mirrors the {@code _sandbox} slot of {@code RunState} and the run-state identity registry. */
class SandboxRunStateSlotTest {

    @BeforeEach
    void reset() {
        SandboxRunStateIdentities.resetForTests();
        SandboxAgentKeyRegistry.resetForTests();
    }

    private static RunState state() {
        return new RunState(
            RunStateSchema.CURRENT_SCHEMA_VERSION,
            RunStateSchema.JAVA_STATE_DIALECT,
            "config-1",
            "run-1",
            10,
            2,
            1,
            RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION,
            "session-1",
            3L,
            List.of(Model.Item.user("hi")),
            new PendingSessionWrite.CompactionPending("session-1", 0, 1, null, null),
            List.of("call-1"),
            new Model.Usage(1, 10, 20),
            List.<ToolGuardrails.InputResult>of(),
            List.<ToolGuardrails.OutputResult>of(),
            List.<Guardrails.InputResult>of(),
            List.<Guardrails.OutputResult>of(),
            Map.of(),
            Map.of(),
            List.of(new RunState.Frame("writer", List.of(Model.Item.user("hi")),
                List.of(Model.Item.user("next")), 0)),
            "resp-1",
            "conv-1"
        );
    }

    private static SerializedSandboxState serialized(String agentKey) {
        SandboxSessionStateEnvelope envelope = SandboxSessionStateEnvelope.of(
            "stub", Map.of("entries", Map.of()), Map.of("sessionId", "s1"));
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put(agentKey, new SerializedSessionEntry(
            "stub", agentKey, agentKey, envelope, true, true, false));
        return new SerializedSandboxState("stub", agentKey, agentKey, envelope, entries);
    }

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

    private static final class DescribableSession implements SandboxSession, SandboxSessionStateProvider {
        private SandboxSessionStateEnvelope envelope;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            if (envelope == null) {
                envelope = SandboxSessionStateEnvelope.of(
                    "stub", Map.of("entries", Map.of()), Map.of("sessionId", "s1"));
            }
            return envelope;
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
            return new byte[] {1};
        }

        @Override
        public void restoreSnapshot(byte[] data) {}

        @Override
        public void close() {}
    }

    @Test
    void theSlotRoundTripsAndDisappearsWhenCleared() {
        RunState base = state();
        assertFalse(base.hasSandboxState(), "a fresh run state has no sandbox slot");
        assertTrue(SandboxRunStateSlot.get(base).isEmpty());
        assertFalse(base.toJson().contains("sandbox"),
            "an absent slot is omitted, exactly like the reference's sandbox: undefined");

        RunState withSlot = SandboxRunStateSlot.set(base, serialized("writer"));

        assertEquals("stub", SandboxRunStateSlot.get(withSlot).orElseThrow().backendId());
        assertTrue(SandboxRunStateSlot.rawSlot(withSlot).isPresent());
        RunState reparsed = RunState.fromJson(withSlot.toJson());
        assertEquals("writer", reparsed.sandbox().get("currentAgentKey"),
            "the slot survives the checkpoint payload");
        assertFalse(base.hasSandboxState(), "the record itself stays immutable");

        RunState cleared = SandboxRunStateSlot.clear(withSlot);
        assertFalse(cleared.hasSandboxState());
        assertFalse(cleared.toJson().contains("sandbox"));
    }

    @Test
    void theIdentityRegistryIsPerRunStateIdentity() {
        RunState first = state();
        RunState lookAlike = state();

        SandboxRunStateIdentities.set(first,
            new SandboxRunStateIdentities.Registry(Map.of(1, "writer"), Map.of("writer", "agent")));

        assertTrue(SandboxRunStateIdentities.get(lookAlike).isEmpty(),
            "two runs are different runs even with equal payloads");
        assertEquals("writer", SandboxRunStateIdentities.get(first).orElseThrow().agentKeys().get(1));

        SandboxRunStateIdentities.clear(first);
        assertTrue(SandboxRunStateIdentities.get(first).isEmpty());
        assertEquals(0, SandboxRunStateIdentities.size());
    }

    @Test
    void aRebuiltManagerKeepsTheKeysThePreviousTurnAllocated() {
        RunState runState = state();
        SandboxRunStateIdentities.set(runState, new SandboxRunStateIdentities.Registry(
            Map.of(1, "writer", 2, "writer_2"), Map.of("writer", "agent-one")));

        SandboxRuntimeManager rebuilt = new SandboxRuntimeManager(new StubClient(), runState);

        assertEquals("writer_3", rebuilt.allocateAgentKey("writer"),
            "the taken keys must not be handed out again");
        assertEquals("agent-one", rebuilt.agentsByKey().get("writer"));
        assertEquals(Optional.of(runState), rebuilt.runState());

        SandboxRuntimeManager fresh = new SandboxRuntimeManager(new StubClient(), state());
        assertEquals("writer", fresh.allocateAgentKey("writer"),
            "a run state without a registry starts from the bare name");
    }

    @Test
    void aTurnWithoutASessionKeepsAPreservedStateItCannotAdopt() {
        RunState runState = SandboxRunStateSlot.set(state(), serialized("writer"));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(), runState);

        manager.finalizeRuntime(null);

        // Nothing is live, so nothing can be closed; the persisted entry still describes a preserved
        // container, and this client cannot reattach to it. Dropping the state would erase the only
        // record of that sandbox, so it stays — the reference keeps it for the same reason.
        assertTrue(SandboxRunStateSlot.get(manager.runState().orElseThrow()).isPresent(),
            "an entry nothing could adopt must survive so the container stays traceable");
    }

    @Test
    void aFinishedTurnWritesItsStateIntoTheRunState() {
        RunState runState = SandboxRunStateSlot.set(state(), serialized("stale"));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(), runState);
        manager.adoptSession("writer", "writer", new DescribableSession(), true);

        manager.finalizeRuntime(null);

        SerializedSandboxState persisted = SandboxRunStateSlot.get(manager.runState().orElseThrow())
            .orElseThrow();
        assertEquals("writer", persisted.currentAgentKey(),
            "the slot describes this turn, not the state it replaced");
        assertTrue(persisted.sessionsByAgent().containsKey("writer"));
    }

    @Test
    void preservedSessionsKeepTheIdentityRegistry() {
        RunState runState = state();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(), runState);
        manager.adoptSession("writer", "writer", new DescribableSession(), true);

        manager.finalizeRuntime(SandboxRuntimeFinalizeArgs.builder()
            .preserveSessionsForInterruption(true)
            .build());

        RunState afterRun = manager.runState().orElseThrow();
        SerializedSandboxState preserved = SandboxRunStateSlot.get(afterRun).orElseThrow();
        assertTrue(preserved.hasPreservedOwnedSessions(),
            "an interrupted run keeps the session it can resume");
        assertTrue(SandboxRunStateIdentities.get(afterRun).isPresent(),
            "and keeps the keys, or the next turn would look under a key nobody owns");
        assertEquals(1, SandboxRunStateIdentities.get(afterRun).orElseThrow().agentKeys().size());
    }

    @Test
    void aLegacyEnvelopeIsRefusedByTheSlot() {
        SandboxSessionStateEnvelope legacy = new SandboxSessionStateEnvelope(
            3, "stub", false, Map.of("entries", Map.of()), null, null, null, false, Map.of(),
            Map.of("sessionId", "s1"));
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("writer", new SerializedSessionEntry(
            "stub", "writer", "writer", legacy, true, true, false));
        SerializedSandboxState state = new SerializedSandboxState(
            "stub", "writer", "writer", legacy, entries);

        io.agenticbox.error.UserError refused = org.junit.jupiter.api.Assertions.assertThrows(
            io.agenticbox.error.UserError.class,
            () -> SandboxRunStateSlot.set(state(), state));

        assertTrue(refused.getMessage().contains(
            "Legacy sandbox session state must be resumed through the Runner"));
    }

    @Test
    void theReleasedVersionFiveEnvelopeIsStillAccepted() {
        SandboxSessionStateEnvelope released = new SandboxSessionStateEnvelope(
            5, "stub", false, Map.of("entries", Map.of()), null, null, null, false, Map.of(),
            Map.of("sessionId", "s1"));
        SerializedSandboxState state = new SerializedSandboxState(
            "stub", "writer", "writer", released, Map.of());

        state.assertUsesCurrentSessionEnvelope();
        RunState withSlot = SandboxRunStateSlot.set(state(), state);
        assertEquals(5, SandboxRunStateSlot.get(withSlot).orElseThrow()
            .sessionState().version(), "version 5 is the released redacted format and stays resumable");
    }

    @Test
    void theSlotIsReSanitizedWhenItIsReadBack() {
        Map<String, Object> mount = new LinkedHashMap<>();
        mount.put("type", "mount");
        mount.put("mountStrategy", Map.of("type", "in_container"));
        mount.put("accessKeyId", "AKIAEXAMPLE");
        SandboxSessionStateEnvelope credentialBearing = new SandboxSessionStateEnvelope(
            6, "stub", false, Map.of("entries", Map.of("data", mount)), null, null, null, false,
            Map.of(), Map.of("sessionId", "s1"));
        SerializedSandboxState state = new SerializedSandboxState(
            "stub", "writer", "writer", credentialBearing, Map.of());

        RunState withSlot = SandboxRunStateSlot.set(state(), state);
        SerializedSandboxState loaded = SandboxRunStateSlot.get(withSlot).orElseThrow();

        @SuppressWarnings("unchecked")
        Map<String, Object> entries =
            (Map<String, Object>) loaded.sessionState().manifest().get("entries");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) entries.get("data");
        assertFalse(data.containsKey("accessKeyId"),
            "a checkpoint is external input: credentials are stripped again on load");
        assertTrue(loaded.sessionState().providerState().containsKey(
            io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS));
    }

    @Test
    void anUnboundManagerRefusesTheSlotOperations() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());

        assertThrowsIllegalState(manager::serializeStateIntoRunState);
        assertThrowsIllegalState(manager::clearRunStateSandbox);
        manager.retainRunStateIdentitiesForPreservedSessions();
        assertEquals(0, SandboxRunStateIdentities.size(), "an unbound manager stores no registry");
    }

    private static void assertThrowsIllegalState(Runnable operation) {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, operation::run);
    }
}
