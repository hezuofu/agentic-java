package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.StartableSandboxSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** {@code ensureSessionStarted}: boot-once semantics, the running probe, and retry after failure. */
class SandboxRuntimeSessionStartTest {

    /** Session that records its start calls and can fail or report itself as already running. */
    private static class StartableSession implements StartableSandboxSession {
        final List<String> starts = new ArrayList<>();
        Boolean running;
        RuntimeException failure;
        int closes;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public void start(String reason) {
            if (failure != null) {
                throw failure;
            }
            starts.add(reason);
        }

        @Override
        public Boolean running() {
            return running;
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
        }
    }

    private static SandboxSession plainSession() {
        return new SandboxSession() {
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
            public void close() {}
        };
    }

    /** Client whose create() hands back the configured session. */
    private static final class StubClient implements SandboxClient {
        private final SandboxSession session;
        final List<SandboxClientCreateArgs> creates = new ArrayList<>();

        StubClient(SandboxSession session) {
            this.session = session;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            creates.add(args);
            return session;
        }
    }

    @Test
    void plainSessionsAreNotStarted() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(plainSession()));

        // No exception, no state: a session without the hook simply has nothing to boot.
        manager.ensureSessionStarted(plainSession(), "writer", "test", true);
    }

    @Test
    void oncePerSessionStartsOnlyTheFirstTime() {
        StartableSession session = new StartableSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));

        manager.ensureSessionStarted(session, "writer", "first", true);
        manager.ensureSessionStarted(session, "writer", "second", true);

        assertEquals(List.of("first"), session.starts);
    }

    @Test
    void withoutOncePerSessionEveryCallStarts() {
        StartableSession session = new StartableSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));

        manager.ensureSessionStarted(session, "writer", "first", false);
        manager.ensureSessionStarted(session, "writer", "second", false);

        assertEquals(List.of("first", "second"), session.starts);
    }

    @Test
    void runningSessionsSkipTheStartCallAndOnlyNeverStartAgain() {
        StartableSession session = new StartableSession();
        session.running = Boolean.TRUE;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));

        manager.ensureSessionStarted(session, "writer", "first", true);
        session.running = Boolean.FALSE;
        manager.ensureSessionStarted(session, "writer", "second", true);

        assertEquals(List.of(), session.starts, "a running session is never started, and the record sticks");
    }

    @Test
    void unknownRunningStateStartsTheSession() {
        StartableSession session = new StartableSession();
        session.running = null;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));

        manager.ensureSessionStarted(session, "writer", "first", true);

        assertEquals(List.of("first"), session.starts);
    }

    @Test
    void failedStartIsForgottenSoTheNextCallRetries() {
        StartableSession session = new StartableSession();
        session.failure = new IllegalStateException("boom");
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));

        IllegalStateException thrown = assertThrows(
            IllegalStateException.class,
            () -> manager.ensureSessionStarted(session, "writer", "first", true));
        assertEquals("boom", thrown.getMessage());

        session.failure = null;
        manager.ensureSessionStarted(session, "writer", "second", true);

        assertEquals(List.of("second"), session.starts);
    }

    @Test
    void creationFailureClosesTheHalfStartedSessionInsteadOfRegisteringIt() {
        StartableSession session = new StartableSession();
        session.failure = new IllegalStateException("boot failed");
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));

        IllegalStateException thrown = assertThrows(
            IllegalStateException.class,
            () -> manager.ensureSession("writer", "writer", null));
        assertEquals("boot failed", thrown.getMessage());
        assertEquals(1, session.closes);
        assertTrue(manager.session("writer").isEmpty(), "a session that cannot boot is never registered");
        assertEquals(Map.of(), manager.closeOwnedSessions(), "nothing is owned, so nothing is closed again");
    }

    @Test
    void onlyAMissingManifestLeavesCreateToTheProvider() {
        StartableSession first = new StartableSession();
        StubClient firstClient = new StubClient(first);
        SandboxRuntimeManager firstManager = new SandboxRuntimeManager(firstClient);

        firstManager.ensureSession("writer", "writer", null);
        assertNull(firstClient.creates.get(0).manifest(),
            "with nothing configured the provider keeps its own root defaults");

        StartableSession second = new StartableSession();
        StubClient secondClient = new StubClient(second);
        SandboxRuntimeManager secondManager = new SandboxRuntimeManager(secondClient);
        io.agenticbox.sandbox.manifest.Manifest configured = io.agenticbox.sandbox.manifest.Manifest.builder()
            .root("/srv")
            .build();

        secondManager.ensureSession("writer", "writer", configured);
        io.agenticbox.sandbox.manifest.Manifest sent = secondClient.creates.get(0).manifest();
        assertNotNull(sent);
        assertNotSame(configured, sent, "the caller's manifest is cloned before it is handed over");
        assertEquals("/srv", sent.root());
    }

    @Test
    void successfulCreationStartsTheSessionBeforeRegisteringIt() {
        StartableSession session = new StartableSession();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient(session));

        SandboxSession created = manager.ensureSession("writer", "writer", null);

        assertEquals(session, created);
        assertEquals(List.of("create"), session.starts,
            "the reference boots a created session with reason create");
        assertEquals(0, session.closes);
        assertNull(session.running);
    }
}
