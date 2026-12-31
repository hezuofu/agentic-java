package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors how {@code ensureSession} prepares and gates the manifest handed to {@code create()}. */
class SandboxRuntimeCreateManifestTest {

    private static final class RecordingSession implements SandboxSession {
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
        public void close() {}
    }

    private static final class RecordingClient implements SandboxClient {
        private final boolean preparesEnvironment;
        final List<SandboxClientCreateArgs> calls = new ArrayList<>();

        RecordingClient(boolean preparesEnvironment) {
            this.preparesEnvironment = preparesEnvironment;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public boolean preparesEnvironment() {
            return preparesEnvironment;
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            calls.add(args);
            return new RecordingSession();
        }
    }

    private static Manifest withEntry() {
        return Manifest.builder().root("/workspace")
            .putEntry("notes.txt", FileEntry.of("hello")).build();
    }

    @Test
    void aConfiguredDefaultManifestIsStillPassed() {
        RecordingClient client = new RecordingClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        manager.ensureSession("writer", "writer", Manifest.create());

        // The reference passes whatever configuration supplied, even a default manifest: withholding
        // is only for the case where nothing was configured at all.
        Manifest sent = client.calls.get(0).manifest();
        assertNotNull(sent);
        assertTrue(sent.isDefault());
    }

    @Test
    void aNullManifestIsWithheldToo() {
        RecordingClient client = new RecordingClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        manager.ensureSession("writer", "writer", null);

        assertNull(client.calls.get(0).manifest(),
            "the client decides whether it needs a manifest to create the session");
    }

    @Test
    void aConfiguredManifestReachesCreateAsAClone() {
        RecordingClient client = new RecordingClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = withEntry();

        manager.ensureSession("writer", "writer", manifest);

        Manifest sent = client.calls.get(0).manifest();
        assertNotNull(sent);
        assertNotSame(manifest, sent, "the caller's manifest must not be handed over by reference");
        assertEquals("/workspace", sent.root());
        assertTrue(sent.entries().containsKey("notes.txt"));
    }

    @Test
    void aNonPreparingClientAlsoGetsACloneWhenNothingNeedsResolving() {
        RecordingClient client = new RecordingClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace")
            .putEnvironment("API_KEY", Environment.resolved(() -> "secret")).build();

        manager.ensureSession("writer", "writer", manifest);

        Manifest sent = client.calls.get(0).manifest();
        assertNotSame(manifest, sent);
        // Resolution belongs to the client unless an environment-credential mount forces it, so the
        // deferred value survives the handover.
        assertTrue(sent.environment().get("API_KEY").hasResolver());
    }

    @Test
    void aPreparingClientKeepsDeferredValuesIntact() {
        RecordingClient client = new RecordingClient(true);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest manifest = Manifest.builder().root("/workspace")
            .putEnvironment("API_KEY", Environment.resolved(() -> "secret")).build();

        manager.ensureSession("writer", "writer", manifest);

        Environment sent = client.calls.get(0).manifest().environment().get("API_KEY");
        assertTrue(sent.hasResolver(),
            "the client that owns environment preparation is the one that resolves those values");
    }
}
