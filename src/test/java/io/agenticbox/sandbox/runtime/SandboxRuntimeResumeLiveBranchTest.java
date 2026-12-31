package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Reattaching an agent key that already holds a live handle. The handle is reused only while it still
 * carries the authority being resumed; otherwise it is discarded and the caller's state is resumed
 * instead, so a reconfiguration can recover without failing the turn.
 */
class SandboxRuntimeResumeLiveBranchTest {

    private static Manifest manifestWithMount(String mountPath) {
        return Manifest.builder().root("/workspace")
            .putEntry("data", new MountEntry(EntryCommon.empty(), null, mountPath, Boolean.TRUE,
                new MountStrategy("local_bind", Map.of()), "local", Map.of(), Map.of()))
            .build();
    }

    private static SandboxSessionStateEnvelope envelope(Manifest manifest) {
        Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
        return SandboxSessionStateEnvelope.of("stub", record, Map.of());
    }

    /** Session that records how often it was closed. */
    private static final class RecordingSession implements SandboxSession {
        private final String name;
        int closeCount;

        RecordingSession(String name) {
            this.name = name;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxExecResult execCommand(io.agenticbox.sandbox.session.ExecCommandArgs args) {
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
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Client that hands out one queued session per resume call and records the manifests it saw. */
    private static final class QueueingResumeClient implements SandboxClient, SandboxResumeClient {
        final List<SandboxSession> queued = new ArrayList<>();
        final List<Manifest> resumedWith = new ArrayList<>();
        boolean optionsInvalidateState;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean requiresFreshCreationForOptions(SandboxSessionStateEnvelope state) {
            return optionsInvalidateState;
        }

        @Override
        public SandboxSession resume(ResumeArgs args) {
            resumedWith.add(args.manifest());
            return queued.remove(0);
        }
    }

    @Test
    void aHandleThatStillMatchesIsReusedWithoutAskingTheClient() {
        QueueingResumeClient client = new QueueingResumeClient();
        RecordingSession first = new RecordingSession("first");
        client.queued.add(first);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = manifestWithMount("/mnt/data");

        SandboxSession resumed = manager.resumeSession("writer", "writer", envelope(manifest), manifest);
        assertSame(first, resumed);
        assertEquals(1, client.resumedWith.size());

        SandboxSession again = manager.resumeSession("writer", "writer", envelope(manifest), manifest);

        assertSame(first, again, "the live handle serves the second call");
        assertEquals(1, client.resumedWith.size(), "the client is not asked to resume again");
        assertEquals(0, first.closeCount);
    }

    @Test
    void aHandleWhoseMountsMovedIsDiscardedAndTheStateResumedInstead() {
        QueueingResumeClient client = new QueueingResumeClient();
        RecordingSession stale = new RecordingSession("stale");
        RecordingSession rebuilt = new RecordingSession("rebuilt");
        client.queued.add(stale);
        client.queued.add(rebuilt);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest before = manifestWithMount("/mnt/data");
        Manifest after = manifestWithMount("/mnt/moved");

        manager.resumeSession("writer", "writer", envelope(before), before);
        SandboxSession resumed = manager.resumeSession("writer", "writer", envelope(after), after);

        assertSame(rebuilt, resumed, "a fresh session comes from the caller's state, not the stale handle");
        assertEquals(1, stale.closeCount, "the stale handle is closed instead of being reused");
        assertEquals(2, client.resumedWith.size());
        assertTrue(manager.ownsSession("writer"));
        assertFalse(stale == resumed);
    }

    @Test
    void optionsThatInvalidateTheStateRefuseTheResumeAndCloseTheLiveHandle() {
        QueueingResumeClient client = new QueueingResumeClient();
        RecordingSession live = new RecordingSession("live");
        client.queued.add(live);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = manifestWithMount("/mnt/data");
        manager.resumeSession("writer", "writer", envelope(manifest), manifest);

        // Nothing can be resumed from this state under the new options, and there is no live handle left
        // to fall back on either: the caller has to start a fresh sandbox deliberately.
        client.optionsInvalidateState = true;

        io.agenticbox.error.UserError error = org.junit.jupiter.api.Assertions.assertThrows(
            io.agenticbox.error.UserError.class,
            () -> manager.resumeSession("writer", "writer", envelope(manifest), manifest));

        assertTrue(error.getMessage().contains("cannot safely replace an owned sandbox"), error.getMessage());
        assertTrue(error.getMessage().contains("\"stub\""), "the message names the client");
        assertEquals(1, live.closeCount, "the live handle is not left running under stale options");
        assertFalse(manager.ownsSession("writer"));
        assertEquals(1, client.resumedWith.size(), "no second resume is attempted");
    }

    @Test
    void theReusedHandleKeepsItsRegisteredAgentName() {
        QueueingResumeClient client = new QueueingResumeClient();
        client.queued.add(new RecordingSession("first"));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = manifestWithMount("/mnt/data");

        manager.resumeSession("writer", "drafting agent", envelope(manifest), manifest);

        assertEquals(Map.of("writer", "drafting agent"), manager.sessionAgentNames());
    }
}
