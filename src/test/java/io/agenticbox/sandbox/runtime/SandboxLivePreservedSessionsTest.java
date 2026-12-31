package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Preserved-session bookkeeping and the rejected-only close path. */
class SandboxLivePreservedSessionsTest {

    private Object owner;
    private StubSession session;

    @BeforeEach
    void setUp() {
        SandboxLivePreservedSessions.resetForTests();
        owner = new Object();
        session = new StubSession("s1");
    }

    private static SerializedSessionEntry entry(String agentKey, boolean preserved, boolean reuseLive,
                                                boolean freshCreation) {
        return new SerializedSessionEntry(
            "fake", agentKey, agentKey,
            SandboxSessionStateEnvelope.of("fake", Map.of(), Map.of("sessionId", agentKey)),
            preserved, reuseLive, freshCreation);
    }

    private static SerializedSandboxState state(Map<String, SerializedSessionEntry> entries) {
        SerializedSessionEntry current = entries.values().iterator().next();
        return new SerializedSandboxState(
            "fake", current.currentAgentKey(), current.currentAgentName(), current.sessionState(), entries);
    }

    @Test
    void rememberKeepsReusableSessions() {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, true, false));

        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", session));

        List<SandboxLivePreservedSessions.Entry> remembered = SandboxLivePreservedSessions.entries(owner);
        assertEquals(1, remembered.size());
        assertSame(session, remembered.get(0).session());
        assertFalse(remembered.get(0).reuseRejected());
        assertFalse(SandboxLivePreservedSessions.hasRejected(owner));
    }

    @Test
    void rememberMarksFreshCreationEntriesAsRejected() {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, false, true));

        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", session));

        assertTrue(SandboxLivePreservedSessions.hasRejected(owner));
        assertEquals(1, SandboxLivePreservedSessions.rejectedEntries(owner).size());
    }

    @Test
    void rememberSkipsUnpreservedAndMissingSessions() {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", false, true, false));
        entries.put("b", entry("b", true, true, false));

        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", session));

        assertTrue(SandboxLivePreservedSessions.entries(owner).isEmpty());
    }

    @Test
    void forgetDropsOnlyNonRejectedEntries() {
        StubSession rejected = new StubSession("s2");
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, true, false));
        entries.put("b", entry("b", true, false, true));

        SandboxLivePreservedSessions.remember(owner, state(entries),
            Map.of("a", session, "b", rejected));
        SandboxLivePreservedSessions.forget(owner);

        List<SandboxLivePreservedSessions.Entry> remembered = SandboxLivePreservedSessions.entries(owner);
        assertEquals(1, remembered.size());
        assertEquals("b", remembered.get(0).agentKey());
        assertTrue(remembered.get(0).reuseRejected());
    }

    @Test
    void handlesCanBeRejectedAndForgotten() {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, true, false));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", session));

        SandboxLivePreservedSessions.rejectHandle(owner, session);
        assertTrue(SandboxLivePreservedSessions.hasRejected(owner));

        SandboxLivePreservedSessions.forgetHandle(owner, session);
        assertTrue(SandboxLivePreservedSessions.entries(owner).isEmpty());
    }

    @Test
    void rememberRejectedHandleReplacesSourceMetadata() {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, true, false));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", session));
        SandboxLivePreservedSessions.Entry source = SandboxLivePreservedSessions.entries(owner).get(0);
        StubSession replacement = new StubSession("s9");

        SandboxLivePreservedSessions.rememberRejectedHandle(owner, source, replacement);
        SandboxLivePreservedSessions.rememberRejectedHandle(owner, source, replacement);

        List<SandboxLivePreservedSessions.Entry> remembered = SandboxLivePreservedSessions.entries(owner);
        assertEquals(2, remembered.size());
        assertTrue(remembered.stream().anyMatch(e -> e.session() == replacement && e.reuseRejected()));
    }

    @Test
    void agentKeysWithoutLiveReuseListsPreservedNonLiveEntries() {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, false, true));
        entries.put("b", entry("b", true, true, false));
        entries.put("c", entry("c", false, false, false));

        assertEquals(java.util.Set.of("a"),
            SandboxLivePreservedSessions.agentKeysWithoutLiveReuse(state(entries)));
    }

    @Test
    void livePreservedSessionPrefersTheRejectedHandle() {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, true, false));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", session));
        StubSession replacement = new StubSession("s2");
        SandboxLivePreservedSessions.Entry source = SandboxLivePreservedSessions.entries(owner).get(0);
        SandboxLivePreservedSessions.rememberRejectedHandle(owner, source, replacement);

        var found = SandboxLivePreservedSessions.livePreservedSession(
            owner, "fake", "a", entry("a", true, true, false));

        assertTrue(found.isPresent());
        assertSame(replacement, found.get().session());
        assertTrue(found.get().reuseRejected());
    }

    @Test
    void managerClosesOnlyRejectedSessions() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StubSession reused = new StubSession("reused");
        StubSession rejected = new StubSession("rejected");
        manager.adoptSession("a", "a", reused, true);
        manager.adoptSession("b", "b", rejected, true);
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, true, false));
        entries.put("b", entry("b", true, false, true));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", reused, "b", rejected));

        SandboxRuntimeManager.LivePreservedCloseResult result =
            manager.closeLivePreservedOwnedSessions(owner, true);

        assertEquals(java.util.Set.of("b"), result.closedAgentKeys());
        assertTrue(rejected.closed);
        assertFalse(reused.closed);
        assertTrue(manager.session("b").isEmpty());
        assertTrue(manager.session("a").isPresent());
        assertFalse(SandboxLivePreservedSessions.hasRejected(owner));
    }

    @Test
    void closeFailureKeepsTheRegistryEntry() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StubSession failing = new StubSession("failing");
        failing.failOnClose = true;
        manager.adoptSession("a", "a", failing, true);
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, false, true));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", failing));

        SandboxRuntimeManager.LivePreservedCloseResult result =
            manager.closeLivePreservedOwnedSessions(owner, true);

        assertTrue(result.closedAgentKeys().isEmpty());
        assertTrue(result.closeErrors().containsKey("a"));
        assertTrue(SandboxLivePreservedSessions.hasRejected(owner),
            "the rejected handle stays registered so a later pass can retry the close");
        assertTrue(manager.session("a").isEmpty(),
            "the registry alias is dropped before the close, as the reference does");
    }

    @Test
    void cleanupPlanIncludesRejectedKeysEvenWhenPersistable() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StatefulStub persistable = new StatefulStub("s1");
        manager.adoptSession("a", "a", persistable, true);
        StubSession rejected = new StubSession("s2");
        manager.adoptSession("b", "b", rejected, true);
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("b", entry("b", true, false, true));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("b", rejected));

        SandboxCleanupPlan plan = manager.planCleanup(true, owner);

        var keys = (SandboxCleanupPlan.CloseTarget.Keys) plan.closeTarget();
        assertEquals(java.util.Set.of("b"), keys.agentKeys());
    }

    @Test
    void onePreservedSessionSharedByTwoKeysIsClosedOnce() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StubSession shared = new StubSession("shared");
        manager.adoptSession("a", "a", shared, true);
        manager.adoptSession("b", "b", shared, true);
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, false, true));
        entries.put("b", entry("b", true, false, true));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", shared, "b", shared));

        SandboxRuntimeManager.LivePreservedCloseResult result =
            manager.closeLivePreservedOwnedSessions(owner, true);

        assertEquals(1, shared.closeCount, "one container shared by two keys is still one close");
        assertEquals(java.util.Set.of("a", "b"), result.closedAgentKeys());
        assertTrue(manager.session("a").isEmpty());
        assertTrue(manager.session("b").isEmpty());
    }

    @Test
    void aSharedFailureIsOneCloseErrorEvenWithTwoKeys() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new FakeClient());
        StubSession failing = new StubSession("failing");
        failing.failOnClose = true;
        manager.adoptSession("a", "a", failing, true);
        manager.adoptSession("b", "b", failing, true);
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        entries.put("a", entry("a", true, false, true));
        entries.put("b", entry("b", true, false, true));
        SandboxLivePreservedSessions.remember(owner, state(entries), Map.of("a", failing, "b", failing));

        SandboxRuntimeManager.LivePreservedCloseResult result =
            manager.closeLivePreservedOwnedSessions(owner, true);

        assertEquals(1, result.closeErrors().size(),
            "the reference reports one failure per session, not one per agent key");
        assertTrue(result.closedAgentKeys().isEmpty());
    }

    private static final class FakeClient implements io.agenticbox.sandbox.client.SandboxClient {
        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            return new StubSession("created");
        }
    }

    private static class StubSession implements SandboxSession {
        private final String id;
        boolean closed;
        boolean failOnClose;
        int closeCount;

        StubSession(String id) {
            this.id = id;
        }

        String id() {
            return id;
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
            if (failOnClose) {
                throw new IllegalStateException("close boom");
            }
            closed = true;
            closeCount++;
        }
    }

    private static final class StatefulStub extends StubSession implements
        io.agenticbox.sandbox.session.SandboxSessionStateProvider {
        StatefulStub(String id) {
            super(id);
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            return SandboxSessionStateEnvelope.of("fake", Map.of(), Map.of("sessionId", id()));
        }
    }
}
