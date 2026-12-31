package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxManifestApplier;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import io.agenticbox.sandbox.session.StartableSandboxSession;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors the provided-session branch of {@code ensureSession} in {@code runtime/manager.ts}. */
class SandboxRuntimeProvidedSessionTest {

    private static class FakeSession implements SandboxSession {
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

    /** Provided session a caller already started: reports its state, takes deltas, records its start. */
    private static final class RunningSession extends FakeSession
        implements SandboxSessionStateProvider, SandboxManifestApplier, StartableSandboxSession {
        private final SandboxSessionStateEnvelope envelope;
        final List<Manifest> applied = new ArrayList<>();
        final List<String> started = new ArrayList<>();

        RunningSession(Manifest manifest) {
            Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
            this.envelope = SandboxSessionStateEnvelope.of("stub", record, Map.of());
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            return envelope;
        }

        @Override
        public Manifest applyManifest(Manifest delta, String runAs) {
            applied.add(delta);
            return delta;
        }

        @Override
        public void start(String reason) {
            started.add(reason);
        }

        @Override
        public Boolean running() {
            return Boolean.FALSE;
        }
    }

    private static final class StubClient implements SandboxClient {
        final boolean preparesEnvironment;
        final List<SandboxSession> creatable = new ArrayList<>();
        int createCalls;

        StubClient(boolean preparesEnvironment) {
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
            createCalls++;
            return creatable.remove(0);
        }
    }

    private static Manifest root(String root) {
        return Manifest.builder().root(root).build();
    }

    private static Manifest withEntry(String path) {
        return Manifest.builder().root("/workspace").putEntry(path, FileEntry.of("hello")).build();
    }

    @Test
    void aProvidedSessionIsReusedInsteadOfCreatingOne() {
        StubClient client = new StubClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        RunningSession provided = new RunningSession(root("/workspace"));

        SandboxSession session = manager.ensureSession("writer", "writer", withEntry("notes.txt"), provided);

        assertSame(provided, session);
        assertSame(provided, manager.session("writer").orElseThrow());
        assertEquals(0, client.createCalls, "reusing a running container must not start a second one");
        assertEquals(List.of("provided"), provided.started, "the boot hook runs once, before first use");
        assertEquals(1, provided.applied.size(), "the additive delta reaches the provider");
        assertTrue(provided.applied.get(0).entries().containsKey("notes.txt"));
        assertFalse(manager.ownsSession("writer"), "a provided session stays the caller's to close");
    }

    @Test
    void aLiveSessionWinsOverTheProvidedOne() {
        StubClient client = new StubClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        FakeSession live = new FakeSession();
        manager.adoptSession("writer", "writer", live, true);
        RunningSession provided = new RunningSession(root("/workspace"));

        SandboxSession session = manager.ensureSession("writer", "writer", withEntry("notes.txt"), provided);

        assertSame(live, session, "a live session is the same container; swapping it would leak it");
        assertTrue(provided.applied.isEmpty(), "the provided session is untouched");
    }

    @Test
    void aProvidedSessionWithoutStateIsRefused() {
        StubClient client = new StubClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        UserError refused = assertThrows(UserError.class,
            () -> manager.ensureSession("writer", "writer", withEntry("notes.txt"), new FakeSession()));

        assertTrue(refused.getMessage().contains("must expose its state envelope"), refused.getMessage());
    }

    @Test
    void aRootChangeOnAProvidedSessionIsRefused() {
        StubClient client = new StubClient(false);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        RunningSession provided = new RunningSession(root("/workspace"));

        UserError refused = assertThrows(UserError.class,
            () -> manager.ensureSession("writer", "writer", root("/elsewhere"), provided));

        assertTrue(refused.getMessage().contains("cannot change manifest.root"), refused.getMessage());
        assertEquals(0, client.createCalls, "a refused update must not silently build a replacement");
        assertTrue(provided.applied.isEmpty(), "nothing reached the provider");
    }

    @Test
    void deferredEnvironmentValuesCannotBeRevalidatedForAProvidedSession() {
        StubClient client = new StubClient(true);
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        Manifest resolved = Manifest.builder().root("/workspace")
            .putEnvironment("API_KEY", Environment.resolved(() -> "secret")).build();
        // A resolver-backed value survives only in a live manifest, so the caller carries it.
        RunningSession provided = new RunningSession(root("/workspace"));

        UserError refused = assertThrows(UserError.class,
            () -> manager.ensureSession("writer", "writer", resolved, provided));

        assertTrue(refused.getMessage().contains("cannot revalidate deferred environment values"),
            refused.getMessage());
        assertTrue(provided.applied.isEmpty());
    }

    @Test
    void aDeferredValueIsDetectedInEitherManifest() {
        Manifest resolved = Manifest.builder()
            .putEnvironment("API_KEY", Environment.resolved(() -> "secret")).build();
        Manifest plain = Manifest.builder().putEnvironment("MODE", Environment.of("fast")).build();

        assertTrue(SandboxRuntimeManager.manifestHasDeferredEnvironmentValues(resolved));
        assertFalse(SandboxRuntimeManager.manifestHasDeferredEnvironmentValues(plain));
        assertFalse(SandboxRuntimeManager.manifestHasDeferredEnvironmentValues(null));
    }
}
