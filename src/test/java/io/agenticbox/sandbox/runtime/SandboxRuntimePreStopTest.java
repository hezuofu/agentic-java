package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors {@code runPreStopHooksBeforeRelease} in runtime/manager.ts. */
class SandboxRuntimePreStopTest {

    private static final class RecordingClient implements SandboxClient {
        private final boolean serializable;

        RecordingClient(boolean serializable) {
            this.serializable = serializable;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public boolean canSerializeSessionState() {
            return serializable;
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    /** Records whether the full pre-stop or only the hooks ran. */
    private static class RecordingSession
            implements SandboxSession, SandboxSessionLifecycle {
        private final boolean failHooks;
        int preStops;
        int hookRuns;

        RecordingSession(boolean failHooks) {
            this.failHooks = failHooks;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public void preStop(LifecycleOptions options) {
            preStops++;
        }

        @Override
        public void runPreStopHooks() throws Exception {
            hookRuns++;
            if (failHooks) {
                throw new IllegalStateException("hook failed");
            }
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
        public void close() {}
    }

    /** A session the client can describe, which is what makes it preservable. */
    private static final class DescribableSession extends RecordingSession
            implements SandboxSessionStateProvider {

        DescribableSession(boolean failHooks) {
            super(failHooks);
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            return SandboxSessionStateEnvelope.of("stub", Map.of(), Map.of());
        }
    }

    @Test
    void nonOwnedSessionsGetTheFullPreStopAndOwnedOnesOnlyTheHooks() {
        DescribableSession owned = new DescribableSession(false);
        RecordingSession borrowed = new RecordingSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient(true));
        manager.adoptSession("writer", "writer", owned, true);
        manager.adoptSession("reviewer", "reviewer", borrowed, false);

        SandboxRuntimeManager.PreStopRelease release = manager.runPreStopHooksBeforeRelease();

        assertEquals(1, borrowed.preStops, "an externally owned session pre-stops now");
        assertEquals(1, borrowed.hookRuns);
        assertEquals(0, owned.preStops, "an owned session keeps its pre-stop for the close lifecycle");
        assertEquals(1, owned.hookRuns, "but its hooks still run so buffered work is flushed");
        assertEquals(Map.of("reviewer", 1, "writer", 1),
            Map.of("reviewer", borrowed.hookRuns, "writer", owned.hookRuns));
        assertEquals(java.util.Set.of("reviewer"), release.preStoppedAgentKeys());
        assertEquals(java.util.Set.of("writer"), release.flushedAgentKeys());
        assertFalse(release.ownedHooksDeferredToClose());
        assertTrue(release.failures().isEmpty());
    }

    @Test
    void oneBorrowedSessionSharedByTwoKeysPreStopsOnce() {
        RecordingSession shared = new RecordingSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient(true));
        manager.adoptSession("first", "first", shared, false);
        manager.adoptSession("second", "second", shared, false);

        SandboxRuntimeManager.PreStopRelease release = manager.runPreStopHooksBeforeRelease();

        assertEquals(1, shared.preStops, "two keys of one session are still one session to shut down");
        assertEquals(1, shared.hookRuns);
        assertEquals(java.util.Set.of("first", "second"), release.preStoppedAgentKeys(),
            "both keys count as pre-stopped, because both pointed at that session");
    }

    @Test
    void aSessionAlreadyPreStoppedIsNotFlushedAgainThroughItsHooks() {
        DescribableSession shared = new DescribableSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient(true));
        manager.adoptSession("borrowed", "borrowed", shared, false);
        manager.adoptSession("owned", "owned", shared, true);

        SandboxRuntimeManager.PreStopRelease release = manager.runPreStopHooksBeforeRelease();

        assertEquals(1, shared.preStops);
        assertEquals(1, shared.hookRuns, "pre-stop already ran the hooks, so the owned key must not run them again");
        assertEquals(java.util.Set.of("borrowed"), release.preStoppedAgentKeys());
        assertTrue(release.flushedAgentKeys().isEmpty());
    }

    @Test
    void ownedSessionsWithoutSerializationKeepTheirHooksForClose() {
        RecordingSession owned = new RecordingSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient(false));
        manager.adoptSession("writer", "writer", owned, true);

        SandboxRuntimeManager.PreStopRelease release = manager.runPreStopHooksBeforeRelease();

        assertTrue(release.flushedAgentKeys().isEmpty());
        assertTrue(release.ownedHooksDeferredToClose());
        assertEquals(0, owned.hookRuns);
    }

    @Test
    void hookFailuresAreReportedButDoNotStopThePhase() {
        DescribableSession failing = new DescribableSession(true);
        RecordingSession healthy = new RecordingSession(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient(true));
        manager.adoptSession("first", "first", failing, true);
        manager.adoptSession("second", "second", healthy, true);

        SandboxRuntimeManager.PreStopRelease release = manager.runPreStopHooksBeforeRelease();

        assertEquals(java.util.Set.of("first"), release.failures().keySet());
        assertTrue(release.flushedAgentKeys().contains("second"));
        assertEquals(1, healthy.hookRuns, "one failing hook does not skip the rest");
    }

    @Test
    void finalizeReportsPreStopFailuresAlongsideCloseFailures() {
        DescribableSession failing = new DescribableSession(true);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new RecordingClient(true));
        manager.adoptSession("writer", "writer", failing, true);

        SandboxCleanupResult result = manager.finalizeRuntime(
            SandboxRuntimeFinalizeArgs.builder().preserveSessionsForInterruption(true).build());

        assertTrue(result.closeErrors().containsKey("writer"));
        assertTrue(result.closedAgentKeys().isEmpty(), "a preserved session is not closed");
    }
}
