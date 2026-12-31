package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxClientOptions;
import io.agenticbox.sandbox.client.SandboxConcurrencyLimits;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.client.SandboxRunConfig;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.snapshot.LocalSnapshotSpec;
import io.agenticbox.sandbox.session.WorkspaceArchiveOptions;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pins how the runtime hands its sandbox run configuration to the provider, mirroring
 * {@code resolveSnapshotSpec} plus the create/resume argument assembly in
 * {@code runtime/manager.ts}: an explicit snapshot wins, a client that accepts default options
 * gets a local one, and options, concurrency ceilings and archive limits are always forwarded.
 *
 * <p>The archive limits are additionally pushed onto the acquired session, because a session that
 * outlives the create call keeps enforcing them for later snapshot restores.</p>
 */
class SandboxRuntimeRunConfigTest {

    @Test
    void aClientWithDefaultOptionsGetsALocalSnapshotAndTheRunLimits() {
        var client = new FakeClient(true);
        var limits = SandboxArchiveLimits.builder().maxMembers(2L).build();
        var config = new SandboxRunConfig(client, SandboxClientOptions.empty(), null, null, null, null,
                new SandboxConcurrencyLimits(3, 4), limits, null);

        var manager = new SandboxRuntimeManager(client, config);
        var session = manager.ensureSession("writer", "writer", Manifest.builder().build());

        var args = client.created;
        assertEquals("local", args.snapshot().type(), "the client accepts the default local snapshot");
        assertSame(limits, args.archiveLimits(), "archive limits reach the provider");
        assertEquals(new SandboxConcurrencyLimits(3, 4), args.concurrencyLimits(),
                "concurrency ceilings reach the provider");
        assertEquals(limits, ((FakeSession) session).archiveLimits,
                "the acquired session keeps enforcing the run's archive limits");
    }

    @Test
    void anExplicitSnapshotWinsOverTheClientDefault() {
        var client = new FakeClient(false);
        var snapshot = LocalSnapshotSpec.of("/var/snapshots");
        var config = new SandboxRunConfig(client, null, null, null, null, snapshot, null, null, null);

        new SandboxRuntimeManager(client, config)
                .ensureSession("writer", "writer", Manifest.builder().build());

        assertSame(snapshot, client.created.snapshot(), "a configured snapshot is used as-is");
        assertNull(client.created.archiveLimits(), "nothing configured means nothing forwarded");
        assertNull(((FakeSession) client.sessions.get(0)).archiveLimits,
                "without limits the session keeps its own defaults");
    }

    @Test
    void aClientWithoutDefaultOptionsAndNoConfigGetsNoSnapshot() {
        var client = new FakeClient(false);

        new SandboxRuntimeManager(client)
                .ensureSession("writer", "writer", Manifest.builder().build());

        assertNull(client.created.snapshot(), "no snapshot is invented for a client that refuses one");
        assertEquals(SandboxClientOptions.empty(), client.created.options());
    }

    @Test
    void aResumedSessionReceivesTheRunLimitsAndOptions() {
        var client = new FakeClient(false);
        var limits = SandboxArchiveLimits.builder().maxMembers(7L).build();
        var options = SandboxClientOptions.empty();
        var config = new SandboxRunConfig(client, options, null, null, null, null, null, limits, null);
        var manifest = Manifest.builder().build();
        var envelope = new io.agenticbox.sandbox.session.SandboxSessionStateEnvelope(
                io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT, "fake", false,
                java.util.Map.of(), null, null, null, true, java.util.Map.of(), java.util.Map.of());

        var resumed = new SandboxRuntimeManager(client, config)
                .resumeExplicitSessionState("writer", "writer", envelope, manifest);

        assertSame(limits, client.resumed.archiveLimits(), "resume receives the run's archive limits");
        assertSame(options, client.resumed.clientOptions(), "resume receives the run's backend options");
        assertEquals(limits, ((FakeSession) resumed).archiveLimits,
                "the resumed session keeps enforcing the run's archive limits");
    }

    /** A session that only records what the runtime applies; boot and I/O are out of scope here. */
    static final class FakeSession implements SandboxSession {
        SandboxArchiveLimits archiveLimits;

        @Override public String backendId() { return "fake"; }

        @Override public void setArchiveLimits(SandboxArchiveLimits limits) { this.archiveLimits = limits; }

        @Override public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException("execCommand");
        }

        @Override public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException("readFile");
        }

        @Override public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException("writeFile");
        }

        @Override public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException("listDirectory");
        }

        @Override public boolean exists(String path) { return false; }

        @Override public byte[] createSnapshot() { return new byte[0]; }

        @Override public byte[] createSnapshot(WorkspaceArchiveOptions options) { return new byte[0]; }

        @Override public void restoreSnapshot(byte[] data) {}

        @Override public void close() {}
    }

    /** Captures the arguments the manager passes to create and resume. */
    static final class FakeClient implements SandboxClient, SandboxResumeClient {
        private final boolean supportsDefaults;
        SandboxClientCreateArgs created;
        ResumeArgs resumed;
        final List<SandboxSession> sessions = new java.util.ArrayList<>();

        FakeClient(boolean supportsDefaults) {
            this.supportsDefaults = supportsDefaults;
        }

        @Override public String backendId() { return "fake"; }

        @Override public boolean supportsDefaultOptions() { return supportsDefaults; }

        @Override public SandboxSession create(SandboxClientCreateArgs args) {
            this.created = args;
            var session = new FakeSession();
            sessions.add(session);
            return session;
        }

        @Override public SandboxSession resume(ResumeArgs args) {
            this.resumed = args;
            var session = new FakeSession();
            sessions.add(session);
            return session;
        }
    }
}
