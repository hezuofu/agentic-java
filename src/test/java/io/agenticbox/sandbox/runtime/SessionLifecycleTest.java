package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pre-stop hooks and cleanup sequencing, mirroring sessionLifecycle.ts. */
class SessionLifecycleTest {

    /** Minimal session that records which lifecycle calls happened. */
    private static class RecordingSession implements SandboxSession, SandboxSessionLifecycle {
        final List<String> calls = new ArrayList<>();
        boolean lifecycleSupported;

        @Override
        public String backendId() {
            return "test";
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
            calls.add("close");
        }

        @Override
        public void preStop(SandboxSessionLifecycle.LifecycleOptions options) {
            calls.add("preStop:" + options.reason());
        }
    }

    /** Session whose stop is implemented, so close must not run. */
    private static class StoppableSession extends RecordingSession {
        @Override
        public void stop(SandboxSessionLifecycle.LifecycleOptions options) {
            calls.add("stop:" + options.reason());
        }
    }

    /** Session with no lifecycle interface at all: cleanup must fall back to close. */
    private static final class PlainSession implements SandboxSession {
        final List<String> calls = new ArrayList<>();

        @Override
        public String backendId() {
            return "plain";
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
            calls.add("close");
        }
    }

    @Test
    void hooksRunOnceUntilANewRegistrationRearmsThem() throws Exception {
        RecordingSession session = new RecordingSession();
        List<String> ran = new ArrayList<>();
        SessionLifecycle.register(session, () -> ran.add("first"));

        SessionLifecycle.runPreStopHooks(session);
        SessionLifecycle.runPreStopHooks(session);
        assertEquals(List.of("first"), ran);

        SessionLifecycle.register(session, () -> ran.add("second"));
        SessionLifecycle.runPreStopHooks(session);

        assertEquals(List.of("first", "first", "second"), ran);
    }

    @Test
    void unregisteringRemovesTheHook() throws Exception {
        RecordingSession session = new RecordingSession();
        List<String> ran = new ArrayList<>();
        Runnable unregister = SessionLifecycle.register(session, () -> ran.add("gone"));
        unregister.run();

        SessionLifecycle.runPreStopHooks(session);

        assertTrue(ran.isEmpty());
    }

    @Test
    void aFailingHookDoesNotStopTheOthersAndTheFirstErrorWins() {
        RecordingSession session = new RecordingSession();
        IllegalStateException first = new IllegalStateException("first");
        List<String> ran = new ArrayList<>();
        SessionLifecycle.register(session, () -> {
            throw first;
        });
        SessionLifecycle.register(session, () -> ran.add("later"));

        Exception error = assertThrows(IllegalStateException.class,
            () -> SessionLifecycle.runPreStopHooks(session));

        assertEquals(List.of("later"), ran);
        assertEquals(first, error);
    }

    @Test
    void cleanupRunsPreStopThenStopAndSkipsClose() throws Exception {
        StoppableSession session = new StoppableSession();

        SessionLifecycle.cleanup(session, null);

        assertEquals(List.of("preStop:cleanup", "stop:cleanup"), session.calls);
    }

    @Test
    void cleanupFallsBackToCloseWhenNoStopPhaseExists() throws Exception {
        PlainSession session = new PlainSession();

        SessionLifecycle.cleanup(session, new SandboxSessionLifecycle.LifecycleOptions("teardown"));

        assertEquals(List.of("close"), session.calls);
    }

    @Test
    void cleanupKeepsTheFirstErrorAndStillRunsLaterSteps() {
        class FailingSession extends StoppableSession {
            @Override
            public void preStop(SandboxSessionLifecycle.LifecycleOptions options) {
                throw new IllegalStateException("preStop failed");
            }
        }
        FailingSession session = new FailingSession();

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> SessionLifecycle.cleanup(session, null));

        assertEquals("preStop failed", error.getMessage());
        assertEquals(List.of("stop:cleanup"), session.calls);
    }

    @Test
    void hooksAlsoRunWhenCleanupDrivesTheSession() throws Exception {
        RecordingSession session = new RecordingSession();
        List<String> ran = new ArrayList<>();
        SessionLifecycle.register(session, () -> ran.add("hook"));

        SessionLifecycle.cleanup(session, null);

        assertEquals(List.of("hook"), ran);
        assertEquals(List.of("preStop:cleanup", "close"), session.calls);
    }
}
