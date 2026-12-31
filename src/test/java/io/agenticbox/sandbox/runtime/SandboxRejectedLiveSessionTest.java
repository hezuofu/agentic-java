package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.error.SandboxLifecycleError;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Rejected-handle replacement and the persisted-state bookkeeping that goes with it. */
class SandboxRejectedLiveSessionTest {

    private static final Object OWNER = new Object();

    /** Minimal session that counts closes and can fail on demand. */
    private static class CountingSession implements SandboxSession {
        int closes;
        RuntimeException closeFailure;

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
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<io.agenticbox.sandbox.session.SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            return new byte[0];
        }

        @Override
        public void restoreSnapshot(byte[] data) {}

        @Override
        public void close() {
            closes++;
            if (closeFailure != null) {
                throw closeFailure;
            }
        }
    }

    private static final class StubClient implements SandboxClient {
        private final String backendId;

        StubClient() {
            this("stub");
        }

        StubClient(String backendId) {
            this.backendId = backendId;
        }

        @Override
        public String backendId() {
            return backendId;
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static SandboxLivePreservedSessions.Entry entry(String agentKey, SandboxSession session) {
        return new SandboxLivePreservedSessions.Entry(
            agentKey, "stub", agentKey, session, false);
    }

    @AfterEach
    void clear() {
        SandboxLivePreservedSessions.resetForTests();
    }

    @Test
    void aliasDetachClearsEveryKeyThatMappedToTheSession() {
        CountingSession session = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", session, true);
        manager.adoptSession("writer_2", "writer", session, true);
        manager.adoptSession("other", "other", new CountingSession(), true);

        Set<String> detached = manager.detachSessionAliases(session);

        assertEquals(Set.of("writer", "writer_2"), detached);
        assertTrue(manager.session("writer").isEmpty());
        assertTrue(manager.session("writer_2").isEmpty());
        assertTrue(manager.session("other").isPresent(), "other sessions are untouched");
        assertEquals(0, session.closes, "detaching must not close");
        assertTrue(manager.agentKeys().contains("writer"), "the key stays allocated for reuse");
    }

    @Test
    void freshCreationFlagKeepsOwnershipButDropsLiveReuse() {
        SerializedSandboxState state = state(Map.of(
            "a", entry("a", true, true, false),
            "b", entry("b", true, true, false)));

        SerializedSandboxState updated = state.withSessionsRequiringFreshCreation(Set.of("a"));

        SerializedSessionEntry a = updated.sessionsByAgent().get("a");
        assertTrue(a.preservedOwnedSession());
        assertFalse(a.reuseLiveSession());
        assertTrue(a.requiresFreshCreation());
        assertTrue(updated.sessionsByAgent().get("b").reuseLiveSession(), "other entries stay reusable");
        assertSame(updated, updated.withSessionsRequiringFreshCreation(Set.of("a")),
            "a no-op update returns the same instance");
        assertSame(state, state.withSessionsRequiringFreshCreation(Set.of("missing")),
            "an unknown key changes nothing");
    }

    @Test
    void droppingTheCurrentEntryRepointsTheStateAtASurvivor() {
        SerializedSandboxState state = state(Map.of(
            "a", entry("a", true, false, false),
            "b", entry("b", true, false, false)));

        SerializedSandboxState updated = state.withoutSessions(Set.of("a"), false).orElseThrow();

        assertEquals("b", updated.currentAgentKey());
        assertEquals(Set.of("b"), updated.sessionsByAgent().keySet());
    }

    @Test
    void droppingEverythingReportsAnEmptyState() {
        SerializedSandboxState state = state(Map.of("a", entry("a", true, false, false)));

        assertTrue(state.withoutSessions(Set.of("a"), false).isEmpty());
    }

    @Test
    void requiringAPreservedSurvivorRejectsAnUnpreservedOne() {
        SerializedSandboxState state = state(Map.of(
            "a", entry("a", true, false, false),
            "b", entry("b", false, false, false)));

        assertTrue(state.withoutSessions(Set.of("a"), true).isEmpty());
        assertTrue(state.withoutSessions(Set.of("a"), false).isPresent());
    }

    @Test
    void liveHandlesAreExcludedFromInvalidation() {
        CountingSession live = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        SerializedSandboxState state = state(Map.of(
            "a", entry("a", true, false, false),
            "b", entry("b", true, false, false)));

        SerializedSandboxState updated = manager.invalidateSerializedSessions(
            state, Set.of("a", "b"), Set.of("a")).orElseThrow();

        assertEquals(Set.of("a"), updated.sessionsByAgent().keySet(),
            "a key with a live handle must not be dropped from persisted state");
        assertEquals(0, live.closes);
    }

    @Test
    void rejectedNonDockerHandlesAreClosedRightAway() {
        CountingSession session = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", session, true);
        SandboxLivePreservedSessions.Entry decision = entry("writer", session);

        Optional<SandboxLivePreservedSessions.Entry> stillOpen =
            manager.prepareRejectedLiveSessionReplacement(OWNER, decision, false);

        assertTrue(stillOpen.isEmpty(), "non-docker handles are released, not handed off");
        assertEquals(1, session.closes);
        assertTrue(manager.session("writer").isEmpty());
        assertEquals(Set.of("writer"), manager.agentKeys(), "the key is still tracked");
    }

    @Test
    void dockerRejectedHandlesStayForTheHandoff() {
        CountingSession session = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient("docker"));

        Optional<SandboxLivePreservedSessions.Entry> stillOpen =
            manager.prepareRejectedLiveSessionReplacement(OWNER, entry("writer", session), false);

        assertTrue(stillOpen.isPresent());
        assertEquals(0, session.closes, "the Docker handoff still needs the handle");
    }

    @Test
    void reusableDecisionsAreNotRejectedAtAll() {
        CountingSession session = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());

        assertTrue(manager.prepareRejectedLiveSessionReplacement(OWNER, entry("writer", session), true).isEmpty());
        assertEquals(0, session.closes);
    }

    @Test
    void replacementClosesTheRejectedHandleAndReturnsTheNewSession() {
        CountingSession rejected = new CountingSession();
        CountingSession replacement = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", rejected, true);

        SandboxSession returned = manager.replaceRejectedLiveSession(
            OWNER, entry("writer", rejected), replacement);

        assertSame(replacement, returned);
        assertEquals(1, rejected.closes);
        assertEquals(0, replacement.closes);
        assertTrue(manager.session("writer").isEmpty(), "the rejected session was detached");
    }

    @Test
    void aFailedRejectedCleanupClosesTheReplacementAndSurfacesTheFirstError() {
        CountingSession rejected = new CountingSession();
        rejected.closeFailure = new IllegalStateException("rejected close failed");
        CountingSession replacement = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());

        IllegalStateException error = assertThrows(
            IllegalStateException.class,
            () -> manager.replaceRejectedLiveSession(OWNER, entry("writer", rejected), replacement));

        assertEquals("rejected close failed", error.getMessage());
        assertEquals(1, replacement.closes, "the replacement is closed so it cannot leak");
    }

    @Test
    void twoFailedCleanupsBecomeOneLifecycleError() {
        CountingSession rejected = new CountingSession();
        rejected.closeFailure = new IllegalStateException("rejected close failed");
        CountingSession replacement = new CountingSession();
        replacement.closeFailure = new IllegalStateException("replacement close failed");
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());

        SandboxLifecycleError error = assertThrows(
            SandboxLifecycleError.class,
            () -> manager.replaceRejectedLiveSession(OWNER, entry("writer", rejected), replacement));

        assertTrue(error.getMessage().contains("and its replacement"));
        assertEquals(2, ((List<?>) error.details().get("errors")).size());
    }

    @Test
    void siblingRejectedHandlesForTheSameKeyAreClosedToo() {
        CountingSession rejected = new CountingSession();
        CountingSession sibling = new CountingSession();
        CountingSession replacement = new CountingSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        SandboxLivePreservedSessions.Entry primary = entry("writer", rejected);
        // Two registry bookkeepings under the same agent key: the merge keeps both handles because
        // their sessions differ, which is exactly the sibling case the replacement has to clean up.
        SandboxLivePreservedSessions.remember(
            OWNER, state(Map.of("writer", entry("writer", true, true, false))), Map.of("writer", rejected));
        SandboxLivePreservedSessions.remember(
            OWNER, state(Map.of("writer", entry("writer", true, true, false))), Map.of("writer", sibling));
        SandboxLivePreservedSessions.rejectHandle(OWNER, sibling);

        manager.replaceRejectedLiveSession(OWNER, primary, replacement);

        assertEquals(1, sibling.closes);
        assertTrue(SandboxLivePreservedSessions.rejectedEntries(OWNER).isEmpty(),
            "closed rejected handles are forgotten");
    }

    private static SerializedSandboxState state(Map<String, SerializedSessionEntry> entries) {
        SandboxSessionStateEnvelope envelope = SandboxSessionStateEnvelope.of("stub", Map.of(), Map.of());
        return new SerializedSandboxState("stub", entries.keySet().iterator().next(), "", envelope, entries);
    }

    private static SerializedSessionEntry entry(
        String agentKey, boolean preserved, boolean reuseLive, boolean fresh
    ) {
        SandboxSessionStateEnvelope envelope = SandboxSessionStateEnvelope.of("stub", Map.of(), Map.of());
        return new SerializedSessionEntry(
            "stub", agentKey, agentKey, envelope, preserved, reuseLive, fresh);
    }
}
